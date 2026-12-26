package com.stockflow.inventory.application;

import com.stockflow.catalog.domain.CatalogData.TrackingMode;
import com.stockflow.expiration.application.AlertEvaluator;
import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.application.IdentityService;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.identity.domain.Role;
import com.stockflow.integration.application.ApiKeyService;
import com.stockflow.integration.domain.IntegrationData.Principal;
import com.stockflow.shared.domain.RequestActor;
import com.stockflow.inventory.domain.InventoryData.*;
import com.stockflow.inventory.domain.Quantity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Casos de uso do estoque: uma transação engloba saldo, ledger, idempotência e auditoria. */
@Service
@Transactional
public class InventoryService {
    private static final int MAX_LINES=100;
    private final InventoryRepository repo;
    private final IdentityService identities;
    private final Clock clock;
    private final AlertEvaluator alerts;
    private final ApiKeyService keys;
    public InventoryService(InventoryRepository repo,IdentityService identities,Clock clock,AlertEvaluator alerts,ApiKeyService keys) {this.repo=repo;this.identities=identities;this.clock=clock;this.alerts=alerts;this.keys=keys;}

    private record Context(UUID tenant,UUID user,Role role,ZoneId zone,boolean integration) {}
    private Context authorize(IdentityPrincipal actor,boolean write,boolean manager) {
        var t=actor.companyId();
        String zone=repo.lockTenant(t,write).orElseThrow(IdentityFailure::invalidCredential);
        var current=identities.current(t,actor.userId());
        if(current.authVersion()!=actor.authVersion()) throw IdentityFailure.invalidCredential();
        if(write && (current.role()==Role.VIEWER || manager && current.role()==Role.OPERATOR)) throw IdentityFailure.forbidden();
        return new Context(t,current.userId(),current.role(),ZoneId.of(zone),false);
    }
    private Context integration(Principal actor,String scope,boolean write) {
        return new Context(actor.companyId(),actor.integrationId(),null,keys.require(actor,scope,write),true);
    }
    private Context read(RequestActor actor,String scope) {
        if(actor instanceof Principal integration)return integration(integration,scope,false);
        if(actor instanceof IdentityPrincipal user)return authorize(user,false,false);
        throw IdentityFailure.invalidCredential();
    }
    private static String required(String value,int max,String label) {
        if(value==null || value.isBlank() || value.length()>max) throw IdentityFailure.validation(label+" inválido.");
        return value.strip();
    }
    private static UUID requiredId(UUID id) {if(id==null) throw IdentityFailure.validation("Identificador obrigatório.");return id;}
    private static void page(int p,int s) {if(p<0 || s<1 || s>100) throw IdentityFailure.validation("Paginação inválida.");}
    private static <T extends Comparable<? super T>> void interval(T from,T to) {
        if(from!=null && to!=null && from.compareTo(to)>0) throw IdentityFailure.validation("Intervalo de datas inválido.");
    }
    private static void date(LocalDate value) {
        if(value!=null && (value.getYear()<1 || value.getYear()>9999)) throw IdentityFailure.validation("Data inválida.");
    }
    private Instant now() {return clock.instant().truncatedTo(ChronoUnit.MICROS);}
    private Location location(UUID t,UUID id) {return repo.location(t,requiredId(id)).orElseThrow(IdentityFailure::notFound);}
    private Item item(UUID t,UUID id) {return repo.item(t,requiredId(id)).orElseThrow(IdentityFailure::notFound);}
    private Batch batch(UUID t,UUID id) {return repo.batch(t,requiredId(id)).orElseThrow(IdentityFailure::notFound);}
    private Movement movement(UUID t,UUID id) {return repo.movement(t,requiredId(id)).orElseThrow(IdentityFailure::notFound);}
    private static void active(Location location) {if(!location.active()) throw IdentityFailure.conflict("LOCATION_ARCHIVED","Local arquivado.");}
    private static void active(Item item) {if(!item.productActive() || !item.variantActive()) throw IdentityFailure.conflict("ITEM_ARCHIVED","Produto ou variante arquivado.");}
    private static void managed(Item item) {if(!item.stockManaged()) throw IdentityFailure.conflict("STOCK_NOT_MANAGED","Produto não possui saldo gerenciado.");}
    private static void nonExpired(Batch batch,LocalDate today) {
        if(batch!=null && batch.expiresOn()!=null && batch.expiresOn().isBefore(today))
            throw IdentityFailure.conflict("BATCH_EXPIRED","Lote vencido não é elegível para esta operação.");
    }
    private void audit(Context c,String action,String resource,UUID id,String request) {
        if(c.integration())repo.auditIntegration(c.tenant(),c.user(),action,resource,id,request);
        else repo.audit(c.tenant(),c.user(),action,resource,id,request);
    }

    // Locais: preservar pelo menos um ativo e impedir arquivamento com saldo ou mínimo positivo.
    public Page<Location> locations(RequestActor actor,int p,int s) {var c=read(actor,"stock:read");page(p,s);return repo.locations(c.tenant(),p,s);}
    public Location createLocation(IdentityPrincipal actor,String name,String request) {
        var c=authorize(actor,true,true);name=required(name,160,"Nome");
        if(repo.locationNameExists(c.tenant(),name,null)) throw IdentityFailure.conflict("LOCATION_NAME_EXISTS","Nome de local já cadastrado.");
        var l=new Location(UUID.randomUUID(),name,true);repo.insertLocation(c.tenant(),l);audit(c,"LOCATION_CREATED","LOCATION",l.id(),request);return l;
    }
    public Location patchLocation(IdentityPrincipal actor,UUID id,LocationPatch patch,String request) {
        var c=authorize(actor,true,true);var old=location(c.tenant(),id);
        var next=new Location(id,patch.name()==null?old.name():required(patch.name(),160,"Nome"),patch.active()==null?old.active():patch.active());
        if(repo.locationNameExists(c.tenant(),next.name(),id)) throw IdentityFailure.conflict("LOCATION_NAME_EXISTS","Nome de local já cadastrado.");
        if(old.active() && !next.active()) {
            if(repo.activeLocations(c.tenant())<=1) throw IdentityFailure.conflict("LAST_LOCATION","Empresa exige ao menos um local ativo.");
            if(repo.locationInUse(c.tenant(),id)) throw IdentityFailure.conflict("LOCATION_IN_USE","Local possui saldo ou política de estoque mínimo.");
        }
        repo.updateLocation(c.tenant(),next);audit(c,"LOCATION_UPDATED","LOCATION",id,request);return next;
    }

    // Lote é cadastrado independentemente da quantidade; o modo somente validade não ganha saldo artificial.
    public Batch createBatch(IdentityPrincipal actor,BatchInput input,String request) {
        var c=authorize(actor,true,false);var t=c.tenant();var item=item(t,input.variantId());active(item);
        if(item.trackingMode()==TrackingMode.NONE) throw IdentityFailure.validation("Produto sem rastreio não admite lote.");
        date(input.manufacturedOn());date(input.expiresOn());interval(input.manufacturedOn(),input.expiresOn());
        if(item.trackingMode()==TrackingMode.EXPIRY && input.expiresOn()==null) throw IdentityFailure.validation("Validade obrigatória para o modo EXPIRY.");
        if(input.supplierId()!=null && !repo.supplierActive(t,input.supplierId()).orElseThrow(IdentityFailure::notFound))
            throw IdentityFailure.conflict("SUPPLIER_ARCHIVED","Fornecedor arquivado.");
        String code=required(input.lotCode(),100,"Código do lote");
        if(repo.lotExists(t,item.id(),code)) throw IdentityFailure.conflict("LOT_CODE_EXISTS","Lote já cadastrado para esta variante.");
        var b=new Batch(UUID.randomUUID(),item.id(),code,input.supplierId(),input.manufacturedOn(),input.expiresOn());
        repo.insertBatch(t,b);audit(c,"BATCH_CREATED","BATCH",b.id(),request);return b;
    }
    public Batch batch(RequestActor actor,UUID id) {return batch(read(actor,"batch:read").tenant(),id);}
    public Page<Batch> batches(RequestActor actor,UUID variant,LocalDate from,LocalDate to,int p,int s) {
        var c=read(actor,"batch:read");page(p,s);date(from);date(to);interval(from,to);
        if(variant!=null) item(c.tenant(),variant);
        return repo.batches(c.tenant(),variant,from,to,p,s);
    }
    public Page<StockPosition> inventory(RequestActor actor,UUID variant,UUID location,UUID batch,int p,int s) {
        var c=read(actor,"stock:read");page(p,s);
        if(variant!=null) item(c.tenant(),variant);if(location!=null) location(c.tenant(),location);if(batch!=null) batch(c.tenant(),batch);
        return repo.inventory(c.tenant(),variant,location,batch,p,s);
    }

    // Estoque mínimo é configuração por variante/local; zero significa desabilitado. Mudança reavalia o alerta na mesma transação.
    public MinimumStock minimum(IdentityPrincipal actor,UUID variant,UUID loc) {
        var c=authorize(actor,false,false);managed(item(c.tenant(),variant));location(c.tenant(),loc);
        return new MinimumStock(Quantity.text(repo.minimum(c.tenant(),variant,loc)));
    }
    public MinimumStock putMinimum(IdentityPrincipal actor,UUID variant,UUID loc,String raw,String request) {
        var c=authorize(actor,true,true);var item=item(c.tenant(),variant);managed(item);active(item);active(location(c.tenant(),loc));
        var quantity=Quantity.parse(raw,item.fractionalAllowed(),false);repo.putMinimum(c.tenant(),variant,loc,quantity);
        alerts.reconcile(c.tenant(),variant);
        audit(c,"MINIMUM_STOCK_UPDATED","VARIANT",variant,request);return new MinimumStock(Quantity.text(quantity));
    }
    public Movement movement(RequestActor actor,UUID id) {return movement(read(actor,"stock:read").tenant(),id);}
    public Page<Movement> movements(RequestActor actor,Instant from,Instant to,int p,int s) {
        var c=read(actor,"stock:read");page(p,s);interval(from,to);return repo.movements(c.tenant(),from,to,p,s);
    }

    // Hash com campos de comprimento explícito (não concatenação ambígua); decimais canônicos tornam retries equivalentes.
    public static String hash(Object... fields) {
        try {
            var digest=MessageDigest.getInstance("SHA-256");
            for(Object field:fields) {
                byte[] bytes=field==null?null:field.toString().getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(4).putInt(bytes==null?-1:bytes.length).array());
                if(bytes!=null) digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch(NoSuchAlgorithmException ex) {throw new IllegalStateException("SHA-256 não disponível",ex);}
    }
    private Movement replay(Context c,String operation,UUID key,String hash) {
        requiredId(key);
        var previous=(c.integration()?repo.integrationIdempotency(c.tenant(),c.user(),key):
                repo.idempotency(c.tenant(),c.user(),operation,key)).orElse(null);
        if(previous==null) return null;
        if(!previous.requestHash().equals(hash)) throw IdentityFailure.conflict("IDEMPOTENCY_CONFLICT","Chave já usada com outro conteúdo.");
        // Resultado histórico independe do saldo atual: nenhuma nova escrita em retry idêntico.
        return movement(c.tenant(),previous.movementId());
    }
    private Movement finish(Context c,String operation,UUID key,String hash,MovementType type,Instant now,
                            String reason,List<MovementLine> lines,UUID original,String request) {
        var m=new Movement(UUID.randomUUID(),type,now,reason,List.copyOf(lines),original);
        if(c.integration()) {
            repo.insertIntegrationMovement(c.tenant(),c.user(),m);
            // Vendas usam deduplicação externa envolvendo todos os itens na mesma transação.
            if(key!=null)repo.saveIntegrationIdempotency(c.tenant(),c.user(),key,hash,m.id());
        } else {
            repo.insertMovement(c.tenant(),c.user(),m);
            repo.saveIdempotency(c.tenant(),c.user(),operation,key,hash,m.id());
        }
        audit(c,type==MovementType.REVERSAL?"MOVEMENT_REVERSED":"MOVEMENT_CREATED","MOVEMENT",m.id(),request);
        return m;
    }
    private MovementLine line(UUID t,Position p,BigDecimal delta,Allocation allocation,Instant now) {
        var after=Quantity.apply(p.quantity(),delta);
        repo.updatePosition(t,p,after,now);
        return new MovementLine(p.id(),Quantity.text(delta),Quantity.text(p.quantity()),Quantity.text(after),allocation);
    }
    private Batch explicitBatch(UUID t,Item item,UUID batchId) {
        if(batchId==null) return null;
        Batch b=batch(t,batchId);
        if(!b.variantId().equals(item.id())) throw IdentityFailure.validation("Lote não pertence à variante.");
        if(item.trackingMode()==TrackingMode.NONE) throw IdentityFailure.validation("Produto sem rastreio não admite lote.");
        return b;
    }
    private static Allocation allocation(UUID batch) {return batch==null?Allocation.NOT_APPLICABLE:Allocation.EXPLICIT;}

    public Movement createMovement(RequestActor actor,UUID key,MovementInput input,String request) {
        if(input.type()==null || input.type()==MovementType.REVERSAL) throw IdentityFailure.validation("Tipo de movimentação inválido.");
        boolean manager=input.type()==MovementType.ADJUST || input.type()==MovementType.DISCARD;
        Context c;
        if(actor instanceof Principal integration) {
            if(input.type()!=MovementType.IN && input.type()!=MovementType.OUT)throw IdentityFailure.forbidden();
            c=integration(integration,"stock:write",true);
        } else if(actor instanceof IdentityPrincipal user)c=authorize(user,true,manager);
        else throw IdentityFailure.invalidCredential();
        return applyMovement(c,requiredId(key),input,request);
    }

    /** Uso interno de evento confirmado: sem retry individual, pois o evento inteiro é atômico. */
    public Movement sale(Principal actor,UUID variant,UUID location,UUID batch,String qty,String request) {
        var c=integration(actor,"sales:write",true);
        return applyMovement(c,null,new MovementInput(MovementType.OUT,variant,location,batch,null,qty,null,"Venda externa"),request);
    }
    private Movement applyMovement(Context c,UUID key,MovementInput input,String request) {
        var t=c.tenant();
        String reason=required(input.reason(),500,"Motivo");
        requiredId(input.variantId());requiredId(input.locationId());
        if((input.type()==MovementType.TRANSFER)!=(input.destinationLocationId()!=null) ||
                input.type()==MovementType.TRANSFER && input.locationId().equals(input.destinationLocationId()))
            throw IdentityFailure.validation("Transferência exige local de destino diferente; outras operações não aceitam destino.");
        if((input.type()==MovementType.ADJUST)!=(input.adjustmentDirection()!=null))
            throw IdentityFailure.validation("Direção do ajuste obrigatória somente para ADJUST.");
        var qty=Quantity.parse(input.quantity(),true,true);
        String hash=hash(input.type(),input.variantId(),input.locationId(),input.batchId(),input.destinationLocationId(),Quantity.text(qty),input.adjustmentDirection(),reason);
        if(key!=null){Movement prior=replay(c,"MOVEMENT",key,hash);if(prior!=null)return prior;}

        var item=item(t,input.variantId());active(item);managed(item);
        qty=Quantity.parse(input.quantity(),item.fractionalAllowed(),true);
        active(location(t,input.locationId()));
        if(input.destinationLocationId()!=null) active(location(t,input.destinationLocationId()));
        var b=explicitBatch(t,item,input.batchId());
        boolean fefo=input.type()==MovementType.OUT && item.trackingMode()==TrackingMode.EXPIRY && b==null;
        if(item.trackingMode()!=TrackingMode.NONE && b==null && !fefo) throw IdentityFailure.validation("Lote obrigatório nesta operação.");
        Instant now=now();LocalDate today=now.atZone(c.zone()).toLocalDate();
        // Venda/saída e recebimento comuns não usam lote vencido. Ajuste físico, descarte e transferência são explícitos.
        if(input.type()==MovementType.IN || input.type()==MovementType.OUT) nonExpired(b,today);
        var lines=new ArrayList<MovementLine>();
        if(fefo) {
            // Lotes mais próximos do vencimento primeiro; resultado registra presunção de separação física.
            BigDecimal remaining=qty;
            var candidates=repo.fefo(t,item.id(),input.locationId(),today);
            for(var position:candidates) {
                if(remaining.signum()==0) break;
                if(lines.size()==MAX_LINES) throw IdentityFailure.conflict("MOVEMENT_LINE_LIMIT","Saída exige mais de 100 lotes; divida a operação.");
                BigDecimal take=position.quantity().min(remaining);
                lines.add(line(t,position,take.negate(),Allocation.FEFO_ASSUMED,now));remaining=remaining.subtract(take);
            }
            if(remaining.signum()>0) throw IdentityFailure.conflict("INSUFFICIENT_STOCK","Saldo elegível insuficiente.");
        } else {
            var from=repo.ensurePosition(t,item.id(),input.locationId(),input.batchId(),now);
            var alloc=allocation(input.batchId());
            switch(input.type()) {
                case IN -> lines.add(line(t,from,qty,alloc,now));
                case OUT,DISCARD -> lines.add(line(t,from,qty.negate(),alloc,now));
                case ADJUST -> lines.add(line(t,from,input.adjustmentDirection()==Direction.INCREASE?qty:qty.negate(),alloc,now));
                case TRANSFER -> {
                    // As duas pernas são atômicas; falha no destino reverte a origem e qualquer posição recém-criada.
                    var to=repo.ensurePosition(t,item.id(),input.destinationLocationId(),input.batchId(),now);
                    lines.add(line(t,from,qty.negate(),alloc,now));lines.add(line(t,to,qty,alloc,now));
                }
                default -> throw IdentityFailure.validation("Tipo inválido.");
            }
        }
        var result=finish(c,"MOVEMENT",key,hash,input.type(),now,reason,lines,null,request);
        alerts.reconcile(t,item.id());return result;
    }

    public Movement reverse(IdentityPrincipal actor,UUID originalId,UUID key,ReversalInput input,String request) {
        var c=authorize(actor,true,true);
        return applyReversal(c,originalId,requiredId(key),input,request);
    }
    /** Só o serviço de integração chama esta compensação após verificar a venda própria. */
    public Movement saleReversal(Principal actor,UUID originalId,List<ReversalLine> lines,String request) {
        var c=integration(actor,"sales:write",true);
        if(!repo.integrationOwnsSale(c.tenant(),c.user(),originalId))throw IdentityFailure.notFound();
        return applyReversal(c,originalId,null,new ReversalInput("Compensação de venda externa",lines),request);
    }
    private Movement applyReversal(Context c,UUID originalId,UUID key,ReversalInput input,String request) {
        var t=c.tenant();String reason=required(input.reason(),500,"Motivo");
        if(input.lines()==null || input.lines().isEmpty() || input.lines().size()>MAX_LINES) throw IdentityFailure.validation("Informe de 1 a 100 linhas para reversão.");
        // Ordenar por posição para hash estável mesmo que o cliente altere a ordem das linhas.
        var amounts=new TreeMap<UUID,BigDecimal>();
        for(var entry:input.lines()) if(amounts.put(requiredId(entry.positionId()),Quantity.parse(entry.quantity(),true,true))!=null)
            throw IdentityFailure.validation("Posição repetida na reversão.");
        var fields=new ArrayList<Object>();fields.add(originalId);fields.add(reason);
        amounts.forEach((id,q)->{fields.add(id);fields.add(Quantity.text(q));});
        String hash=hash(fields.toArray());
        if(key!=null){Movement prior=replay(c,"REVERSAL",key,hash);if(prior!=null)return prior;}
        var original=movement(t,originalId);
        if(original.type()==MovementType.REVERSAL) throw IdentityFailure.conflict("REVERSAL_OF_REVERSAL","Reversão de reversão não é permitida; realize ajuste autorizado.");
        var originalLines=new HashMap<UUID,MovementLine>();original.lines().forEach(l->originalLines.put(l.positionId(),l));
        if(original.type()==MovementType.TRANSFER && (amounts.size()!=2 || !amounts.keySet().equals(originalLines.keySet()) ||
                amounts.firstEntry().getValue().compareTo(amounts.lastEntry().getValue())!=0))
            throw IdentityFailure.validation("Reversão de transferência exige ambas as posições e quantidades iguais.");

        Instant now=now();LocalDate today=now.atZone(c.zone()).toLocalDate();var lines=new ArrayList<MovementLine>();
        for(var entry:amounts.entrySet()) {
            var originalLine=originalLines.get(entry.getKey());
            if(originalLine==null) throw IdentityFailure.validation("Posição não pertence à movimentação original.");
            var position=repo.position(t,entry.getKey()).orElseThrow(IdentityFailure::notFound);
            var item=item(t,position.variantId());active(item);managed(item);active(location(t,position.locationId()));
            BigDecimal qty=Quantity.parse(Quantity.text(entry.getValue()),item.fractionalAllowed(),true);
            BigDecimal originalDelta=new BigDecimal(originalLine.delta());
            var already=repo.reversedQuantity(t,originalId,position.id());
            if(already.add(qty).compareTo(originalDelta.abs())>0) throw IdentityFailure.conflict("REVERSAL_LIMIT","Quantidade excede o restante reversível.");
            // Reversão que repõe saldo vencido requer processo físico de ajuste/descarte; nunca liberar retorno automático.
            BigDecimal delta=originalDelta.signum()>0?qty.negate():qty;
            if(delta.signum()>0 && position.batchId()!=null) nonExpired(batch(t,position.batchId()),today);
            lines.add(line(t,position,delta,c.integration() && originalLine.allocation()==Allocation.FEFO_ASSUMED?Allocation.FEFO_ASSUMED:allocation(position.batchId()),now));
        }
        var result=finish(c,"REVERSAL",key,hash,MovementType.REVERSAL,now,reason,lines,originalId,request);
        // Todas as linhas originais pertencem à mesma variante.
        alerts.reconcile(t,repo.position(t,lines.getFirst().positionId()).orElseThrow().variantId());return result;
    }
}
