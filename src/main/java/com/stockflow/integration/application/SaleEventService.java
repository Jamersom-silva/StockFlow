package com.stockflow.integration.application;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.integration.domain.IntegrationData.*;
import com.stockflow.inventory.application.InventoryRepository;
import com.stockflow.inventory.application.InventoryService;
import com.stockflow.inventory.domain.InventoryData.*;
import com.stockflow.inventory.domain.Quantity;
import com.stockflow.shared.domain.RequestActor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Uma única transação serializada por empresa: evento, movimentos, saldos, alertas e retries. */
@Service
@Transactional(timeout=30)
public class SaleEventService {
    private static final int MAX_ITEMS=100;
    private final IntegrationRepository repo;
    private final InventoryRepository inventory;
    private final InventoryService stock;
    private final ApiKeyService keys;
    private final Clock clock;
    public SaleEventService(IntegrationRepository repo,InventoryRepository inventory,InventoryService stock,ApiKeyService keys,Clock clock){
        this.repo=repo;this.inventory=inventory;this.stock=stock;this.keys=keys;this.clock=clock;
    }
    private static String text(String value,int max,String label){
        if(value==null || value.isBlank() || value.length()>max || value.codePoints().anyMatch(Character::isISOControl))
            throw IdentityFailure.validation(label+" inválido.");
        return value.strip();
    }
    private static String external(String value){return text(value,128,"Identificador externo");}
    private record ItemKey(String sku,UUID batch) {}
    private record Normalized(String external,EventType type,String original,UUID location,List<SaleItem> items,String hash) {}

    // Normalização: ordem dos itens e escala decimal não alteram a identidade da requisição.
    private static Normalized normalize(SaleEvent input){
        String id=external(input.externalEventId());var type=input.eventType();
        if(type==null || input.locationId()==null || input.items()==null || input.items().isEmpty() || input.items().size()>MAX_ITEMS)
            throw IdentityFailure.validation("Informe tipo, local e de 1 a 100 itens.");
        String original=input.originalExternalEventId()==null?null:external(input.originalExternalEventId());
        if((type==EventType.SALE)!=(original==null) || id.equals(original))
            throw IdentityFailure.validation("Venda não aceita evento original; compensação exige venda original distinta.");
        var items=new ArrayList<SaleItem>();var seen=new HashSet<ItemKey>();
        var unspecified=new HashSet<String>();var specified=new HashSet<String>();
        for(var item:input.items()){
            if(item==null)throw IdentityFailure.validation("Item inválido.");
            String sku=text(text(item.sku(),80,"SKU").toLowerCase(Locale.ROOT),80,"SKU");
            if(!seen.add(new ItemKey(sku,item.batchId())))throw IdentityFailure.validation("SKU/lote repetido; consolide as quantidades.");
            if(item.batchId()==null)unspecified.add(sku);else specified.add(sku);
            items.add(new SaleItem(sku,item.batchId(),Quantity.text(Quantity.parse(item.quantity(),true,true))));
        }
        if(!Collections.disjoint(unspecified,specified))throw IdentityFailure.validation("Não misture lote omitido e explícito para o mesmo SKU.");
        items.sort(Comparator.comparing(SaleItem::sku).thenComparing(SaleItem::batchId,Comparator.nullsFirst(Comparator.naturalOrder())));
        var fields=new ArrayList<Object>();Collections.addAll(fields,id,type,original,input.locationId());
        for(var item:items)Collections.addAll(fields,item.sku(),item.batchId(),item.quantity());
        return new Normalized(id,type,original,input.locationId(),List.copyOf(items),InventoryService.hash(fields.toArray()));
    }
    private SaleResult result(UUID t,UUID i,Event e){
        return new SaleResult(e.externalId(),repo.movements(t,i,e.id()).stream().map(EventMovement::movementId).toList(),e.acceptedAt());
    }
    private static void same(Event e,Normalized n){
        if(!e.hash().equals(n.hash()))throw IdentityFailure.conflict("IDEMPOTENCY_CONFLICT","Identificador de evento ou retry já usado com outro conteúdo.");
    }
    public SaleResult accept(Principal actor,UUID retry,SaleEvent input,String request){
        keys.require(actor,"sales:write",true);
        if(retry==null)throw IdentityFailure.validation("Idempotency-Key UUID obrigatório.");
        UUID t=actor.companyId(),i=actor.integrationId();
        var n=normalize(input);
        // Primeiro a chave de retry; depois o identificador durável do PDV, inclusive após rotação.
        var previous=repo.retry(t,i,retry).orElse(null);
        if(previous!=null){same(previous,n);return result(t,i,previous);}
        previous=repo.event(t,i,n.external()).orElse(null);
        if(previous!=null){same(previous,n);repo.saveRetry(t,i,retry,previous.id());return result(t,i,previous);}
        var event=new Event(UUID.randomUUID(),n.external(),n.type(),n.location(),null,n.hash(),clock.instant().truncatedTo(ChronoUnit.MICROS));
        var moves=new ArrayList<EventMovement>();
        if(n.type()==EventType.SALE){
            for(var item:n.items()){
                UUID variant=inventory.variantBySku(t,item.sku()).orElseThrow(IdentityFailure::notFound);
                var movement=stock.sale(actor,variant,n.location(),item.batchId(),item.quantity(),request);
                moves.add(new EventMovement(movement.id(),item.sku()));
            }
        }else{
            var original=repo.event(t,i,n.original()).orElseThrow(IdentityFailure::notFound);
            if(original.type()!=EventType.SALE || !original.locationId().equals(n.location()))
                throw IdentityFailure.conflict("INVALID_ORIGINAL_EVENT","Compensação exige venda original no mesmo local.");
            event=new Event(event.id(),event.externalId(),event.type(),event.locationId(),original.id(),event.hash(),event.acceptedAt());
            moves.addAll(compensate(actor,n,original,request));
        }
        repo.insertEvent(t,i,event,moves);
        repo.saveRetry(t,i,retry,event.id());
        repo.audit(t,i,true,"EXTERNAL_EVENT_ACCEPTED","EXTERNAL_EVENT",event.id(),request);
        return result(t,i,event);
    }

    // Planeja apenas as linhas da venda original (inclusive FEFO), subtraindo todas as reversões.
    private record Remaining(UUID movement,UUID position,String sku,UUID batch,BigDecimal quantity) {}
    private List<EventMovement> compensate(Principal actor,Normalized n,Event original,String request){
        UUID t=actor.companyId(),i=actor.integrationId();var remaining=new ArrayList<Remaining>();
        for(var entry:repo.movements(t,i,original.id())){
            var m=inventory.movement(t,entry.movementId()).orElseThrow(IdentityFailure::notFound);
            for(var line:m.lines()){
                var pos=inventory.position(t,line.positionId()).orElseThrow(IdentityFailure::notFound);
                var amount=new BigDecimal(line.delta()).abs().subtract(inventory.reversedQuantity(t,m.id(),pos.id()));
                if(amount.signum()>0)remaining.add(new Remaining(m.id(),pos.id(),entry.sku(),pos.batchId(),amount));
            }
        }
        // Quantidade devolvida é alocada às posições originais, nunca a lotes ou mercadorias arbitrárias.
        var plan=new LinkedHashMap<UUID,Map<UUID,BigDecimal>>();
        for(var item:n.items()){
            BigDecimal need=Quantity.parse(item.quantity(),true,true);
            for(var r:remaining){
                if(need.signum()==0)break;
                if(!r.sku().equals(item.sku()) || item.batchId()!=null && !item.batchId().equals(r.batch()))continue;
                var positions=plan.computeIfAbsent(r.movement(),ignored->new LinkedHashMap<>());
                BigDecimal available=r.quantity().subtract(positions.getOrDefault(r.position(),BigDecimal.ZERO));
                if(available.signum()<=0)continue;
                BigDecimal take=available.min(need);
                positions.merge(r.position(),take,BigDecimal::add);need=need.subtract(take);
            }
            if(need.signum()>0)throw IdentityFailure.conflict("REVERSAL_LIMIT","Quantidade excede o restante reversível da venda original.");
        }
        // Cancelamento encerra o saldo reversível integral; devolução pode ser parcial.
        if(n.type()==EventType.CANCELLATION && remaining.stream().anyMatch(r->r.quantity().compareTo(plan.getOrDefault(r.movement(),Map.of()).getOrDefault(r.position(),BigDecimal.ZERO))!=0))
            throw IdentityFailure.conflict("PARTIAL_CANCELLATION","Cancelamento deve compensar todas as quantidades restantes; use RETURN para devolução parcial.");
        var moves=new ArrayList<EventMovement>();
        for(var m:plan.entrySet()){
            if(m.getValue().isEmpty())continue;
            var lines=m.getValue().entrySet().stream().map(e->new ReversalLine(e.getKey(),Quantity.text(e.getValue()))).toList();
            var result=stock.saleReversal(actor,m.getKey(),lines,request);
            String sku=remaining.stream().filter(r->r.movement().equals(m.getKey())).findFirst().orElseThrow().sku();
            moves.add(new EventMovement(result.id(),sku));
        }
        return moves;
    }

    // Reconciliação: somente a própria integração, ou OWNER com identificação explícita.
    public SaleResult get(RequestActor actor,UUID integrationId,String externalId){
        UUID t,i;
        if(actor instanceof Principal p){
            keys.require(p,"sales:write",false);t=p.companyId();i=p.integrationId();
            if(integrationId!=null && !integrationId.equals(i))throw IdentityFailure.notFound();
        }else if(actor instanceof IdentityPrincipal user){
            if(integrationId==null)throw IdentityFailure.validation("Informe integrationId para reconciliação administrativa.");
            keys.get(user,integrationId);t=user.companyId();i=integrationId;
        }else throw IdentityFailure.invalidCredential();
        return result(t,i,repo.event(t,i,external(externalId)).orElseThrow(IdentityFailure::notFound));
    }
}
