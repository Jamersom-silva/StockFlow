package com.stockflow.expiration.application;

import com.stockflow.catalog.domain.CatalogData.TrackingMode;
import com.stockflow.expiration.domain.ExpirationData.*;
import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.application.IdentityService;
import com.stockflow.identity.domain.IdentityData.ExpirationPolicy;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.identity.domain.Role;
import com.stockflow.integration.application.ApiKeyService;
import com.stockflow.integration.domain.IntegrationData.Principal;
import com.stockflow.shared.domain.RequestActor;
import com.stockflow.inventory.application.InventoryRepository;
import com.stockflow.inventory.domain.InventoryData.*;
import com.stockflow.inventory.domain.Quantity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Conferências e reconhecimento são transacionais; o principal autenticado define o tenant. */
@Service
@Transactional
public class ExpirationService {
    private final ExpirationRepository repo;
    private final InventoryRepository inventory;
    private final IdentityService identities;
    private final AlertEvaluator evaluator;
    private final Clock clock;
    private final ApiKeyService keys;
    public ExpirationService(ExpirationRepository repo,InventoryRepository inventory,IdentityService identities,AlertEvaluator evaluator,Clock clock,ApiKeyService keys) {
        this.repo=repo;this.inventory=inventory;this.identities=identities;this.evaluator=evaluator;this.clock=clock;this.keys=keys;
    }
    private UUID authorize(IdentityPrincipal actor,boolean write,boolean manager) {
        UUID tenant=actor.companyId();
        inventory.lockTenant(tenant,write).orElseThrow(IdentityFailure::invalidCredential);
        var current=identities.current(tenant,actor.userId());
        if(current.authVersion()!=actor.authVersion()) throw IdentityFailure.invalidCredential();
        if(write && (current.role()==Role.VIEWER || manager && current.role()==Role.OPERATOR)) throw IdentityFailure.forbidden();
        return tenant;
    }
    private static void page(int p,int s) {if(p<0 || s<1 || s>100) throw IdentityFailure.validation("Paginação inválida.");}
    private Instant now(){return clock.instant().truncatedTo(ChronoUnit.MICROS);}
    private Item item(UUID t,UUID v){return inventory.item(t,v).orElseThrow(IdentityFailure::notFound);}
    private Location location(UUID t,UUID l){return inventory.location(t,l).orElseThrow(IdentityFailure::notFound);}
    private Batch batch(UUID t,UUID b){return inventory.batch(t,b).orElseThrow(IdentityFailure::notFound);}
    private Inspection inspection(UUID t,UUID id){return repo.inspection(t,id).orElseThrow(IdentityFailure::notFound);}
    private ExpirationRepository.ProductConfig product(UUID t,UUID p){return repo.product(t,p).orElseThrow(IdentityFailure::notFound);}
    private static void requireExpiry(ExpirationRepository.ProductConfig p) {
        if(p.mode()!=TrackingMode.EXPIRY) throw IdentityFailure.conflict("EXPIRATION_NOT_TRACKED","Produto não controla validade.");
    }

    // Política efetiva: limites da empresa quando não há override; apenas gestor configura.
    public ExpirationPolicy policy(IdentityPrincipal actor,UUID id) {
        var p=product(authorize(actor,false,false),id);requireExpiry(p);return p.policy();
    }
    public ExpirationPolicy putPolicy(IdentityPrincipal actor,UUID id,ExpirationPolicy policy,String request) {
        UUID t=authorize(actor,true,true);var p=product(t,id);requireExpiry(p);
        if(!p.active()) throw IdentityFailure.conflict("ITEM_ARCHIVED","Produto arquivado.");
        if(!policy.valid()) throw IdentityFailure.validation("Limites de validade devem ser não negativos e estritamente decrescentes.");
        repo.putPolicy(t,id,policy);evaluator.reconcile(t,null);
        inventory.audit(t,actor.userId(),"EXPIRATION_POLICY_UPDATED","PRODUCT",id,request);return policy;
    }

    // O hash delimita os campos e normaliza decimais, sem depender da ordenação de propriedades JSON.
    private static String hash(Object... fields) {
        try {
            var digest=MessageDigest.getInstance("SHA-256");
            for(Object field:fields) {
                byte[] bytes=field==null?null:field.toString().getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(4).putInt(bytes==null?-1:bytes.length).array());
                if(bytes!=null) digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch(java.security.NoSuchAlgorithmException ex){throw new IllegalStateException("SHA-256 indisponível",ex);}
    }
    public Inspection create(IdentityPrincipal actor,UUID key,InspectionInput input,String request) {
        UUID t=authorize(actor,true,false);
        if(key==null || input.variantId()==null || input.locationId()==null) throw IdentityFailure.validation("Identificadores obrigatórios.");
        if(input.notes()!=null && input.notes().length()>500) throw IdentityFailure.validation("Notas excedem 500 caracteres.");
        String notes=input.notes()==null?null:input.notes().strip();
        String qty=Quantity.text(Quantity.parse(input.observedQuantity(),true,false));
        String hash=hash(input.variantId(),input.locationId(),input.batchId(),qty,notes);
        var replay=repo.replay(t,actor.userId(),key).orElse(null);
        if(replay!=null) {
            if(!replay.requestHash().equals(hash)) throw IdentityFailure.conflict("IDEMPOTENCY_CONFLICT","Chave já usada com outro conteúdo.");
            return inspection(t,replay.inspectionId());
        }

        var item=item(t,input.variantId());var location=location(t,input.locationId());
        if(!item.variantActive() || !item.productActive() || !location.active()) throw IdentityFailure.conflict("ITEM_ARCHIVED","Produto, variante ou local arquivado.");
        Quantity.parse(qty,item.fractionalAllowed(),false);
        if((item.trackingMode()==TrackingMode.NONE)!=(input.batchId()==null))
            throw IdentityFailure.validation("Informe lote para modo rastreado; NONE não admite lote.");
        if(input.batchId()!=null && !batch(t,input.batchId()).variantId().equals(item.id()))
            throw IdentityFailure.validation("Lote não pertence à variante.");
        var result=new Inspection(UUID.randomUUID(),item.id(),location.id(),input.batchId(),qty,now(),actor.userId(),item.stockManaged(),notes);
        // Não chama atualização de stock_positions: divergência é evidência, não movimento.
        repo.insertInspection(t,result);repo.saveReplay(t,actor.userId(),key,hash,result.id());
        evaluator.reconcile(t,item.id());
        inventory.audit(t,actor.userId(),"INSPECTION_CREATED","INSPECTION",result.id(),request);return result;
    }
    public Inspection get(IdentityPrincipal actor,UUID id){return inspection(authorize(actor,false,false),id);}
    public Page<Inspection> inspections(IdentityPrincipal actor,UUID variant,UUID location,UUID batch,int p,int s) {
        UUID t=authorize(actor,false,false);page(p,s);
        if(variant!=null)item(t,variant);if(location!=null)location(t,location);if(batch!=null)batch(t,batch);
        return repo.inspections(t,variant,location,batch,p,s);
    }
    public Page<Alert> alerts(RequestActor actor,State state,UUID location,Severity severity,int p,int s) {
        UUID t;
        if(actor instanceof Principal integration){keys.require(integration,"alerts:read",false);t=integration.companyId();}
        else if(actor instanceof IdentityPrincipal user)t=authorize(user,false,false);
        else throw IdentityFailure.invalidCredential();
        page(p,s);if(location!=null)location(t,location);
        return repo.alerts(t,state,location,severity,p,s);
    }
    public Alert acknowledge(IdentityPrincipal actor,UUID id,String request) {
        UUID t=authorize(actor,true,false);
        var alert=repo.alert(t,id).orElseThrow(IdentityFailure::notFound);
        if(alert.state()==State.RESOLVED) throw IdentityFailure.conflict("ALERT_RESOLVED","Alerta já resolvido.");
        if(alert.state()==State.OPEN) {
            repo.acknowledge(t,id,actor.userId(),now());
            inventory.audit(t,actor.userId(),"ALERT_ACKNOWLEDGED","ALERT",id,request);
        }
        return repo.alert(t,id).orElseThrow(IdentityFailure::notFound);
    }
}
