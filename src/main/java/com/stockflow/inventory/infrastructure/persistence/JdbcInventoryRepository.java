package com.stockflow.inventory.infrastructure.persistence;

import com.stockflow.catalog.domain.CatalogData.TrackingMode;
import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.inventory.application.InventoryRepository;
import com.stockflow.inventory.domain.InventoryData.*;
import com.stockflow.inventory.domain.Quantity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** SQL parametrizado; todos os conjuntos e relações são limitados ao tenant autenticado. */
@Repository
public class JdbcInventoryRepository implements InventoryRepository {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    public JdbcInventoryRepository(JdbcTemplate jdbc) {this.jdbc=jdbc;this.named=new NamedParameterJdbcTemplate(jdbc);}
    private <T> Optional<T> one(String sql,RowMapper<T> mapper,Object... args) {
        return jdbc.query(sql,mapper,args).stream().findFirst();
    }
    private long count(String sql,Object... args) {return jdbc.queryForObject(sql,Long.class,args);}
    private static long offset(int p,int s) {return (long)p*s;}
    private static final RowMapper<Location> LOCATION=(r,n)->new Location(r.getObject("id",UUID.class),r.getString("name"),r.getBoolean("active"));
    private static final RowMapper<Batch> BATCH=(r,n)->new Batch(r.getObject("id",UUID.class),r.getObject("variant_id",UUID.class),
            r.getString("lot_code"),r.getObject("supplier_id",UUID.class),r.getObject("manufactured_on",LocalDate.class),r.getObject("expires_on",LocalDate.class));
    private static final RowMapper<Position> POSITION=(r,n)->new Position(r.getObject("id",UUID.class),r.getObject("variant_id",UUID.class),
            r.getObject("location_id",UUID.class),r.getObject("batch_id",UUID.class),r.getBigDecimal("quantity"),r.getLong("version"),r.getTimestamp("updated_at").toInstant());
    private static final RowMapper<Movement> MOVEMENT=(r,n)->new Movement(r.getObject("id",UUID.class),MovementType.valueOf(r.getString("type")),
            r.getTimestamp("occurred_at").toInstant(),r.getString("reason"),List.of(),r.getObject("reverses_movement_id",UUID.class));

    // Mesma trava da identidade e do catálogo: não permitir mudança concorrente de papel, unidade ou rastreio.
    @Override public Optional<String> lockTenant(UUID t,boolean write) {
        return one("SELECT time_zone FROM tenants WHERE id=? AND active "+(write?"FOR UPDATE":"FOR SHARE"),(r,n)->r.getString(1),t);
    }

    @Override public Optional<Location> location(UUID t,UUID id) {return one("SELECT * FROM locations WHERE tenant_id=? AND id=?",LOCATION,t,id);}
    @Override public Page<Location> locations(UUID t,int p,int s) {
        return new Page<>(jdbc.query("SELECT * FROM locations WHERE tenant_id=? ORDER BY lower(name),id LIMIT ? OFFSET ?",LOCATION,t,s,offset(p,s)),p,s,count("SELECT count(*) FROM locations WHERE tenant_id=?",t));
    }
    @Override public void insertLocation(UUID t,Location l) {
        jdbc.update("INSERT INTO locations(id,tenant_id,name,active) VALUES (?,?,?,?)",l.id(),t,l.name(),l.active());
    }
    @Override public void updateLocation(UUID t,Location l) {
        jdbc.update("UPDATE locations SET name=?,active=? WHERE tenant_id=? AND id=?",l.name(),l.active(),t,l.id());
    }
    @Override public boolean locationNameExists(UUID t,String name,UUID except) {
        return count("SELECT count(*) FROM locations WHERE tenant_id=? AND lower(name)=lower(?) AND id IS DISTINCT FROM ?",t,name,except)>0;
    }
    @Override public long activeLocations(UUID t) {return count("SELECT count(*) FROM locations WHERE tenant_id=? AND active",t);}
    @Override public boolean locationInUse(UUID t,UUID id) {
        return count("SELECT count(*) FROM stock_positions WHERE tenant_id=? AND location_id=? AND quantity>0",t,id)>0 ||
               count("SELECT count(*) FROM minimum_stock_policies WHERE tenant_id=? AND location_id=? AND minimum_quantity>0",t,id)>0 ||
               count("SELECT count(*) FROM latest_inspections WHERE tenant_id=? AND location_id=? AND observed_quantity>0",t,id)>0;
    }

    // Dados atuais da variante e de seu produto são lidos de forma conjunta.
    @Override public Optional<UUID> variantBySku(UUID t,String sku) {
        return one("SELECT id FROM variants WHERE tenant_id=? AND lower(sku)=lower(?)",(r,n)->r.getObject(1,UUID.class),t,sku);
    }
    @Override public Optional<Item> item(UUID t,UUID id) {
        return one("""
                SELECT v.id,v.active AS variant_active,p.active AS product_active,p.stock_managed,p.tracking_mode,v.fractional_allowed
                FROM variants v JOIN products p ON p.tenant_id=v.tenant_id AND p.id=v.product_id
                WHERE v.tenant_id=? AND v.id=?
                """,(r,n)->new Item(r.getObject("id",UUID.class),r.getBoolean("variant_active"),r.getBoolean("product_active"),
                r.getBoolean("stock_managed"),TrackingMode.valueOf(r.getString("tracking_mode")),r.getBoolean("fractional_allowed")),t,id);
    }
    @Override public Optional<Boolean> supplierActive(UUID t,UUID supplier) {
        return one("SELECT active FROM suppliers WHERE tenant_id=? AND id=?",(r,n)->r.getBoolean(1),t,supplier);
    }
    @Override public Optional<Batch> batch(UUID t,UUID id) {return one("SELECT * FROM batches WHERE tenant_id=? AND id=?",BATCH,t,id);}
    @Override public boolean lotExists(UUID t,UUID variant,String code) {
        return count("SELECT count(*) FROM batches WHERE tenant_id=? AND variant_id=? AND lower(lot_code)=lower(?)",t,variant,code)>0;
    }
    @Override public void insertBatch(UUID t,Batch b) {
        jdbc.update("INSERT INTO batches(id,tenant_id,variant_id,lot_code,supplier_id,manufactured_on,expires_on) VALUES (?,?,?,?,?,?,?)",
                b.id(),t,b.variantId(),b.lotCode(),b.supplierId(),b.manufacturedOn(),b.expiresOn());
    }
    @Override public Page<Batch> batches(UUID t,UUID variant,LocalDate from,LocalDate to,int p,int s) {
        var where=new StringBuilder(" WHERE tenant_id=?");var args=new ArrayList<Object>();args.add(t);
        if(variant!=null){where.append(" AND variant_id=?");args.add(variant);}
        if(from!=null){where.append(" AND expires_on>=?");args.add(from);}
        if(to!=null){where.append(" AND expires_on<=?");args.add(to);}
        long total=count("SELECT count(*) FROM batches"+where,args.toArray());args.add(s);args.add(offset(p,s));
        return new Page<>(jdbc.query("SELECT * FROM batches"+where+" ORDER BY expires_on NULLS LAST,created_at,id LIMIT ? OFFSET ?",BATCH,args.toArray()),p,s,total);
    }

    @Override public Optional<Position> position(UUID t,UUID id) {
        return one("SELECT * FROM stock_positions WHERE tenant_id=? AND id=? FOR UPDATE",POSITION,t,id);
    }
    @Override public Position ensurePosition(UUID t,UUID variant,UUID location,UUID batch,Instant now) {
        // A constraint NULLS NOT DISTINCT protege até a criação concorrente de uma posição sem lote.
        jdbc.update("""
                INSERT INTO stock_positions(id,tenant_id,variant_id,location_id,batch_id,updated_at) VALUES (?,?,?,?,?,?)
                ON CONFLICT (tenant_id,variant_id,location_id,batch_id) DO NOTHING
                """,UUID.randomUUID(),t,variant,location,batch,Timestamp.from(now));
        return one("SELECT * FROM stock_positions WHERE tenant_id=? AND variant_id=? AND location_id=? AND batch_id IS NOT DISTINCT FROM ? FOR UPDATE",
                POSITION,t,variant,location,batch).orElseThrow(()->new IllegalStateException("Stock position missing after insert."));
    }
    @Override public List<Position> fefo(UUID t,UUID variant,UUID location,LocalDate today) {
        // Exclusão de vencidos e desempate determinístico. Limitar trabalho: uma operação suporta até 100 linhas.
        return jdbc.query("""
                SELECT p.* FROM stock_positions p JOIN batches b ON b.tenant_id=p.tenant_id AND b.variant_id=p.variant_id AND b.id=p.batch_id
                WHERE p.tenant_id=? AND p.variant_id=? AND p.location_id=? AND p.quantity>0 AND b.expires_on>=?
                ORDER BY b.expires_on,b.created_at,b.id LIMIT 101 FOR UPDATE OF p
                """,POSITION,t,variant,location,today);
    }
    @Override public Page<StockPosition> inventory(UUID t,UUID variant,UUID location,UUID batch,int p,int s) {
        var where=new StringBuilder(" WHERE tenant_id=?");var args=new ArrayList<Object>();args.add(t);
        if(variant!=null){where.append(" AND variant_id=?");args.add(variant);}
        if(location!=null){where.append(" AND location_id=?");args.add(location);}
        if(batch!=null){where.append(" AND batch_id=?");args.add(batch);}
        long total=count("SELECT count(*) FROM stock_positions"+where,args.toArray());args.add(s);args.add(offset(p,s));
        var rows=jdbc.query("SELECT * FROM stock_positions"+where+" ORDER BY variant_id,location_id,batch_id NULLS FIRST,id LIMIT ? OFFSET ?",POSITION,args.toArray());
        return new Page<>(rows.stream().map(x->new StockPosition(x.id(),x.variantId(),x.locationId(),x.batchId(),Quantity.text(x.quantity()),x.updatedAt())).toList(),p,s,total);
    }
    @Override public void updatePosition(UUID t,Position before,BigDecimal after,Instant now) {
        int updated=jdbc.update("UPDATE stock_positions SET quantity=?,updated_at=?,version=version+1 WHERE tenant_id=? AND id=? AND version=?",
                after,Timestamp.from(now),t,before.id(),before.version());
        if(updated!=1) throw IdentityFailure.conflict("STOCK_CONCURRENT_UPDATE","Saldo alterado; repita a operação com a mesma chave.");
    }

    // Carrega as linhas de todas as movimentações da página em uma consulta adicional (sem N+1).
    private List<Movement> withLines(UUID t,List<Movement> movements) {
        if(movements.isEmpty()) return movements;
        var ids=movements.stream().map(Movement::id).toList();
        Map<UUID,List<MovementLine>> grouped=new HashMap<>();
        named.query("SELECT * FROM movement_lines WHERE tenant_id=:tenant AND movement_id IN (:ids) ORDER BY movement_id,line_no",
                Map.of("tenant",t,"ids",ids),r->{
                    UUID id=r.getObject("movement_id",UUID.class);
                    grouped.computeIfAbsent(id,k->new ArrayList<>()).add(new MovementLine(r.getObject("position_id",UUID.class),
                            Quantity.text(r.getBigDecimal("delta")),Quantity.text(r.getBigDecimal("quantity_before")),Quantity.text(r.getBigDecimal("quantity_after")),
                            Allocation.valueOf(r.getString("allocation"))));
                });
        return movements.stream().map(m->new Movement(m.id(),m.type(),m.occurredAt(),m.reason(),List.copyOf(grouped.getOrDefault(m.id(),List.of())),m.reversesMovementId())).toList();
    }
    @Override public Optional<Movement> movement(UUID t,UUID id) {
        return withLines(t,jdbc.query("SELECT * FROM movements WHERE tenant_id=? AND id=?",MOVEMENT,t,id)).stream().findFirst();
    }
    @Override public Page<Movement> movements(UUID t,Instant from,Instant to,int p,int s) {
        var where=new StringBuilder(" WHERE tenant_id=?");var args=new ArrayList<Object>();args.add(t);
        if(from!=null){where.append(" AND occurred_at>=?");args.add(Timestamp.from(from));}
        if(to!=null){where.append(" AND occurred_at<=?");args.add(Timestamp.from(to));}
        long total=count("SELECT count(*) FROM movements"+where,args.toArray());args.add(s);args.add(offset(p,s));
        return new Page<>(withLines(t,jdbc.query("SELECT * FROM movements"+where+" ORDER BY occurred_at DESC,id DESC LIMIT ? OFFSET ?",MOVEMENT,args.toArray())),p,s,total);
    }
    @Override public void insertMovement(UUID t,UUID actor,Movement m) {
        insertMovement(t,actor,m,"USER");
    }
    @Override public void insertIntegrationMovement(UUID t,UUID actor,Movement m) {
        insertMovement(t,actor,m,"INTEGRATION");
    }
    private void insertMovement(UUID t,UUID actor,Movement m,String actorType) {
        jdbc.update("INSERT INTO movements(id,tenant_id,type,reason,occurred_at,actor_id,actor_type,reverses_movement_id) VALUES (?,?,?,?,?,?,?,?)",
                m.id(),t,m.type().name(),m.reason(),Timestamp.from(m.occurredAt()),actor,actorType,m.reversesMovementId());
        int number=0;
        for(var line:m.lines()) jdbc.update("""
                INSERT INTO movement_lines(tenant_id,movement_id,line_no,position_id,delta,quantity_before,quantity_after,allocation)
                VALUES (?,?,?,?,?,?,?,?)
                """,t,m.id(),++number,line.positionId(),new BigDecimal(line.delta()),new BigDecimal(line.quantityBefore()),
                new BigDecimal(line.quantityAfter()),line.allocation().name());
    }
    @Override public boolean integrationOwnsSale(UUID t,UUID actor,UUID movementId) {
        return count("""
            SELECT count(*) FROM movements m JOIN external_event_movements em ON em.tenant_id=m.tenant_id AND em.movement_id=m.id
            JOIN external_events e ON e.tenant_id=em.tenant_id AND e.integration_id=em.integration_id AND e.id=em.event_id
            WHERE m.tenant_id=? AND m.actor_type='INTEGRATION' AND m.actor_id=? AND m.id=? AND m.type='OUT' AND e.event_type='SALE' AND e.integration_id=?
            """,t,actor,movementId,actor)>0;
    }
    @Override public BigDecimal reversedQuantity(UUID t,UUID original,UUID position) {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(abs(l.delta)),0) FROM movement_lines l JOIN movements m ON m.tenant_id=l.tenant_id AND m.id=l.movement_id
                WHERE l.tenant_id=? AND m.reverses_movement_id=? AND l.position_id=?
                """,BigDecimal.class,t,original,position);
    }
    @Override public Optional<Idempotency> idempotency(UUID t,UUID actor,String operation,UUID key) {
        return one("SELECT request_hash,movement_id FROM idempotency_records WHERE tenant_id=? AND principal_type='USER' AND principal_id=? AND operation=? AND idempotency_key=?",
                (r,n)->new Idempotency(r.getString("request_hash"),r.getObject("movement_id",UUID.class)),t,actor,operation,key);
    }
    @Override public void saveIdempotency(UUID t,UUID actor,String operation,UUID key,String hash,UUID movementId) {
        jdbc.update("""
                INSERT INTO idempotency_records(tenant_id,principal_type,principal_id,operation,idempotency_key,request_hash,response_status,movement_id)
                VALUES (?,'USER',?,?,?,?,201,?)
                """,t,actor,operation,key,hash,movementId);
    }
    @Override public Optional<Idempotency> integrationIdempotency(UUID t,UUID actor,UUID key) {
        return one("SELECT request_hash,movement_id FROM integration_movement_requests WHERE tenant_id=? AND integration_id=? AND idempotency_key=?",
                (r,n)->new Idempotency(r.getString("request_hash"),r.getObject("movement_id",UUID.class)),t,actor,key);
    }
    @Override public void saveIntegrationIdempotency(UUID t,UUID actor,UUID key,String hash,UUID movementId) {
        jdbc.update("INSERT INTO integration_movement_requests(tenant_id,integration_id,idempotency_key,request_hash,movement_id) VALUES (?,?,?,?,?)",t,actor,key,hash,movementId);
    }
    @Override public BigDecimal minimum(UUID t,UUID variant,UUID location) {
        return jdbc.queryForObject("SELECT coalesce((SELECT minimum_quantity FROM minimum_stock_policies WHERE tenant_id=? AND variant_id=? AND location_id=?),0)",
                BigDecimal.class,t,variant,location);
    }
    @Override public void putMinimum(UUID t,UUID v,UUID l,BigDecimal value) {
        jdbc.update("""
                INSERT INTO minimum_stock_policies(tenant_id,variant_id,location_id,minimum_quantity) VALUES (?,?,?,?)
                ON CONFLICT (tenant_id,variant_id,location_id) DO UPDATE SET minimum_quantity=excluded.minimum_quantity
                """,t,v,l,value);
    }
    @Override public void audit(UUID t,UUID actor,String action,String resource,UUID id,String requestId) {
        audit(t,actor,"USER",action,resource,id,requestId);
    }
    @Override public void auditIntegration(UUID t,UUID actor,String action,String resource,UUID id,String requestId) {
        audit(t,actor,"INTEGRATION",action,resource,id,requestId);
    }
    private void audit(UUID t,UUID actor,String actorType,String action,String resource,UUID id,String requestId) {
        jdbc.update("INSERT INTO audit_events(id,tenant_id,actor_type,actor_id,action,resource_type,resource_id,request_id,occurred_at) VALUES (?,?,?,?,?,?,?,?,now())",
                UUID.randomUUID(),t,actorType,actor,action,resource,id,requestId);
    }
}
