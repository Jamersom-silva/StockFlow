package com.stockflow.expiration.infrastructure.persistence;

import com.stockflow.catalog.domain.CatalogData.TrackingMode;
import com.stockflow.expiration.application.ExpirationRepository;
import com.stockflow.expiration.domain.ExpirationData.*;
import com.stockflow.identity.domain.IdentityData.ExpirationPolicy;
import com.stockflow.inventory.domain.InventoryData.Page;
import com.stockflow.inventory.domain.Quantity;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Consultas parametrizadas e projeções: nunca retorna registros de outra empresa. */
@Repository
public class JdbcExpirationRepository implements ExpirationRepository {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    public JdbcExpirationRepository(JdbcTemplate jdbc){this.jdbc=jdbc;this.named=new NamedParameterJdbcTemplate(jdbc);}
    private static UUID id(ResultSet r,String c)throws SQLException{return r.getObject(c,UUID.class);}
    private static Instant instant(ResultSet r,String c)throws SQLException {var ts=r.getTimestamp(c);return ts==null?null:ts.toInstant();}
    private static String quantity(ResultSet r,String c)throws SQLException {var q=r.getBigDecimal(c);return q==null?null:Quantity.text(q);}
    private <T> Optional<T> one(String sql,RowMapper<T> mapper,Object... args){return jdbc.query(sql,mapper,args).stream().findFirst();}
    private static final RowMapper<Inspection> INSPECTION=(r,n)->new Inspection(id(r,"id"),id(r,"variant_id"),id(r,"location_id"),id(r,"batch_id"),
            quantity(r,"observed_quantity"),instant(r,"observed_at"),id(r,"observed_by_user_id"),r.getBoolean("stock_managed"),r.getString("notes"));
    private static final RowMapper<Alert> ALERT=(r,n)->new Alert(id(r,"id"),AlertType.valueOf(r.getString("type")),id(r,"variant_id"),
            id(r,"location_id"),id(r,"batch_id"),State.valueOf(r.getString("state")),Severity.valueOf(r.getString("severity")),
            r.getLong("episode"),r.getObject("expires_on",LocalDate.class),quantity(r,"recorded_quantity"),quantity(r,"observed_quantity"),
            instant(r,"last_inspected_at"),r.getBoolean("stale"),instant(r,"updated_at"));
    // Coalesce aplica defaults atuais do tenant sem copiar valores para cada produto.
    @Override public Optional<ProductConfig> product(UUID t,UUID p){
        return one("""
            SELECT p.tracking_mode,p.active,
                coalesce(e.preventive_days,t.preventive_days) preventive_days,coalesce(e.attention_days,t.attention_days) attention_days,
                coalesce(e.urgent_days,t.urgent_days) urgent_days,coalesce(e.critical_days,t.critical_days) critical_days,
                coalesce(e.stale_days,t.stale_days) stale_days
            FROM products p JOIN tenants t ON t.id=p.tenant_id
            LEFT JOIN expiration_policies e ON e.tenant_id=p.tenant_id AND e.product_id=p.id
            WHERE p.tenant_id=? AND p.id=?
            """,(r,n)->new ProductConfig(TrackingMode.valueOf(r.getString("tracking_mode")),r.getBoolean("active"),
                new ExpirationPolicy(r.getInt("preventive_days"),r.getInt("attention_days"),r.getInt("urgent_days"),r.getInt("critical_days"),r.getInt("stale_days"))),t,p);
    }
    @Override public void putPolicy(UUID t,UUID p,ExpirationPolicy e){
        jdbc.update("""
            INSERT INTO expiration_policies(tenant_id,product_id,preventive_days,attention_days,urgent_days,critical_days,stale_days)
            VALUES (?,?,?,?,?,?,?) ON CONFLICT (tenant_id,product_id) DO UPDATE SET
                preventive_days=excluded.preventive_days,attention_days=excluded.attention_days,urgent_days=excluded.urgent_days,
                critical_days=excluded.critical_days,stale_days=excluded.stale_days
            """,t,p,e.preventiveDays(),e.attentionDays(),e.urgentDays(),e.criticalDays(),e.staleDays());
    }
    @Override public Optional<Inspection> inspection(UUID t,UUID id){return one("SELECT * FROM inspections WHERE tenant_id=? AND id=?",INSPECTION,t,id);}
    @Override public void insertInspection(UUID t,Inspection i){
        jdbc.update("""
            INSERT INTO inspections(id,tenant_id,variant_id,location_id,batch_id,observed_quantity,observed_at,observed_by_user_id,stock_managed,notes)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            """,i.id(),t,i.variantId(),i.locationId(),i.batchId(),new BigDecimal(i.observedQuantity()),Timestamp.from(i.observedAt()),i.observedBy(),i.stockManaged(),i.notes());
    }
    @Override public Optional<InspectionReplay> replay(UUID t,UUID actor,UUID key){
        return one("""
            SELECT request_hash,inspection_id FROM idempotency_records WHERE tenant_id=? AND principal_type='USER'
            AND principal_id=? AND operation='INSPECTION' AND idempotency_key=?
            """,(r,n)->new InspectionReplay(r.getString("request_hash"),id(r,"inspection_id")),t,actor,key);
    }
    @Override public void saveReplay(UUID t,UUID actor,UUID key,String hash,UUID inspection){
        jdbc.update("""
            INSERT INTO idempotency_records(tenant_id,principal_type,principal_id,operation,idempotency_key,request_hash,response_status,inspection_id)
            VALUES (?,'USER',?,'INSPECTION',?,?,201,?)
            """,t,actor,key,hash,inspection);
    }
    private static void filter(StringBuilder where,List<Object> args,String column,Object val){
        if(val!=null){where.append(" AND ").append(column).append("=?");args.add(val);}
    }
    private <T> Page<T> page(String table,StringBuilder where,List<Object> args,String order,RowMapper<T> mapper,int p,int s){
        long total=jdbc.queryForObject("SELECT count(*) FROM "+table+where,Long.class,args.toArray());
        args.add(s);args.add((long)p*s);
        return new Page<>(jdbc.query("SELECT * FROM "+table+where+" ORDER BY "+order+" LIMIT ? OFFSET ?",mapper,args.toArray()),p,s,total);
    }
    @Override public Page<Inspection> inspections(UUID t,UUID variant,UUID loc,UUID batch,int p,int s){
        var where=new StringBuilder(" WHERE tenant_id=?");var args=new ArrayList<Object>();args.add(t);
        filter(where,args,"variant_id",variant);filter(where,args,"location_id",loc);filter(where,args,"batch_id",batch);
        return page("inspections",where,args,"observed_at DESC,sequence_no DESC",INSPECTION,p,s);
    }
    @Override public Page<Alert> alerts(UUID t,State state,UUID loc,Severity severity,int p,int s){
        var where=new StringBuilder(" WHERE tenant_id=?");var args=new ArrayList<Object>();args.add(t);
        if(state==null)where.append(" AND state<>'RESOLVED'");else filter(where,args,"state",state.name());
        filter(where,args,"location_id",loc);filter(where,args,"severity",severity==null?null:severity.name());
        return page("alerts",where,args,"CASE severity WHEN 'EXPIRED' THEN 5 WHEN 'CRITICAL' THEN 4 WHEN 'URGENT' THEN 3 WHEN 'ATTENTION' THEN 2 ELSE 1 END DESC, updated_at DESC,id",ALERT,p,s);
    }
    @Override public Optional<Alert> alert(UUID t,UUID id){return one("SELECT * FROM alerts WHERE tenant_id=? AND id=?",ALERT,t,id);}
    @Override public void acknowledge(UUID t,UUID id,UUID actor,Instant now){
        jdbc.update("UPDATE alerts SET state='ACKNOWLEDGED',acknowledged_at=?,acknowledged_by=?,updated_at=? WHERE tenant_id=? AND id=? AND state='OPEN'",
                Timestamp.from(now),actor,Timestamp.from(now),t,id);
    }
    @Override public List<UUID> activeTenantsAfter(UUID after,int limit){
        return jdbc.query("SELECT id FROM tenants WHERE active AND (CAST(? AS uuid) IS NULL OR id>?) ORDER BY id LIMIT ?",(r,n)->id(r,"id"),after,after,limit);
    }

    /*
     * Reavaliação em conjunto, sob a trava da empresa: união das posições e últimas conferências,
     * cálculo de data civil no fuso do tenant, transição dos episódios existentes e criação dos novos.
     * O UPDATE e o INSERT observam o mesmo snapshot. A constraint parcial é uma segunda defesa.
     * Estoque mínimo usa soma de saldo CONTÁBIL por local; não presume baixa de estoque por inspeção.
     */
    private static final String RECONCILE_SQL="""
        WITH ctx AS (
            SELECT t.*,CAST(:at AS timestamptz) AS evaluated_at,
                (CAST(:at AS timestamptz) AT TIME ZONE t.time_zone)::date AS today
            FROM tenants t WHERE t.id=:tenant AND t.active
        ), scoped AS (
            SELECT v.id variant_id,p.stock_managed,p.tracking_mode,(v.active AND p.active) active,
                coalesce(e.preventive_days,t.preventive_days) preventive_days,
                coalesce(e.attention_days,t.attention_days) attention_days,
                coalesce(e.urgent_days,t.urgent_days) urgent_days,
                coalesce(e.critical_days,t.critical_days) critical_days,
                coalesce(e.stale_days,t.stale_days) stale_days
            FROM ctx t JOIN variants v ON v.tenant_id=t.id
            JOIN products p ON p.tenant_id=t.id AND p.id=v.product_id
            LEFT JOIN expiration_policies e ON e.tenant_id=t.id AND e.product_id=p.id
            WHERE CAST(:variant AS uuid) IS NULL OR v.id=:variant
        ), positions AS (
            SELECT s.* FROM stock_positions s JOIN scoped v ON v.variant_id=s.variant_id WHERE s.tenant_id=:tenant
        ), observed AS (
            SELECT i.* FROM latest_inspections i JOIN scoped v ON v.variant_id=i.variant_id WHERE i.tenant_id=:tenant
        ), keys AS (
            SELECT variant_id,location_id,batch_id FROM positions WHERE batch_id IS NOT NULL
            UNION SELECT variant_id,location_id,batch_id FROM observed WHERE batch_id IS NOT NULL
        ), expiration AS (
            SELECT 'EXPIRATION'::varchar type,k.variant_id,k.location_id,k.batch_id,b.expires_on,
                CASE WHEN v.stock_managed THEN coalesce(s.quantity,0) ELSE NULL END recorded_quantity,
                i.observed_quantity,i.observed_at last_inspected_at,
                coalesce(t.today-(i.observed_at AT TIME ZONE t.time_zone)::date>=v.stale_days,false) stale,
                CASE WHEN NOT(v.active AND l.active) OR NOT (coalesce(s.quantity,0)>0 OR coalesce(i.observed_quantity,0)>0) THEN NULL
                    WHEN b.expires_on<t.today THEN 5
                    WHEN b.expires_on-t.today<=v.critical_days THEN 4
                    WHEN b.expires_on-t.today<=v.urgent_days THEN 3
                    WHEN b.expires_on-t.today<=v.attention_days THEN 2
                    WHEN b.expires_on-t.today<=v.preventive_days THEN 1 ELSE NULL END rank
            FROM keys k JOIN scoped v ON v.variant_id=k.variant_id CROSS JOIN ctx t
            JOIN locations l ON l.tenant_id=t.id AND l.id=k.location_id
            JOIN batches b ON b.tenant_id=t.id AND b.variant_id=k.variant_id AND b.id=k.batch_id
            LEFT JOIN positions s ON s.variant_id=k.variant_id AND s.location_id=k.location_id AND s.batch_id=k.batch_id
            LEFT JOIN observed i ON i.variant_id=k.variant_id AND i.location_id=k.location_id AND i.batch_id=k.batch_id
            WHERE v.tracking_mode='EXPIRY' AND b.expires_on IS NOT NULL
        ), totals AS (
            SELECT variant_id,location_id,sum(quantity) quantity FROM positions GROUP BY variant_id,location_id
        ), minimum AS (
            SELECT 'LOW_STOCK'::varchar type,m.variant_id,m.location_id,NULL::uuid batch_id,NULL::date expires_on,
                coalesce(s.quantity,0) recorded_quantity,NULL::numeric observed_quantity,NULL::timestamptz last_inspected_at,false stale,
                CASE WHEN v.active AND l.active AND v.stock_managed AND t.stock_alert_enabled AND m.minimum_quantity>0
                    AND coalesce(s.quantity,0)<m.minimum_quantity THEN 2 ELSE NULL END rank
            FROM minimum_stock_policies m JOIN scoped v ON v.variant_id=m.variant_id CROSS JOIN ctx t
            JOIN locations l ON l.tenant_id=t.id AND l.id=m.location_id
            LEFT JOIN totals s ON s.variant_id=m.variant_id AND s.location_id=m.location_id
            WHERE m.tenant_id=t.id
        ), candidates AS (
            SELECT * FROM expiration UNION ALL SELECT * FROM minimum
        ), desired AS (
            SELECT c.*,(ARRAY['PREVENTIVE','ATTENTION','URGENT','CRITICAL','EXPIRED'])[c.rank] severity FROM candidates c
        ), changes AS (
            SELECT a.id,d.variant_id IS NOT NULL has_evidence,d.rank,d.severity,d.recorded_quantity,d.observed_quantity,d.last_inspected_at,d.stale,
                (d.rank>CASE a.severity WHEN 'EXPIRED' THEN 5 WHEN 'CRITICAL' THEN 4 WHEN 'URGENT' THEN 3 WHEN 'ATTENTION' THEN 2 ELSE 1 END) escalated
            FROM alerts a LEFT JOIN desired d ON d.type=a.type AND d.variant_id=a.variant_id AND d.location_id=a.location_id
                AND d.batch_id IS NOT DISTINCT FROM a.batch_id
            WHERE a.tenant_id=:tenant AND a.state<>'RESOLVED' AND (CAST(:variant AS uuid) IS NULL OR a.variant_id=:variant)
        ), updated AS (
            UPDATE alerts a SET
                state=CASE WHEN c.rank IS NULL THEN 'RESOLVED' WHEN c.escalated THEN 'OPEN' ELSE a.state END,
                severity=coalesce(c.severity,a.severity),
                recorded_quantity=CASE WHEN c.has_evidence THEN c.recorded_quantity ELSE a.recorded_quantity END,
                observed_quantity=CASE WHEN c.has_evidence THEN c.observed_quantity ELSE a.observed_quantity END,
                last_inspected_at=CASE WHEN c.has_evidence THEN c.last_inspected_at ELSE a.last_inspected_at END,
                stale=CASE WHEN c.has_evidence THEN c.stale ELSE a.stale END,
                resolved_at=CASE WHEN c.rank IS NULL THEN t.evaluated_at ELSE NULL END,
                acknowledged_at=CASE WHEN c.escalated THEN NULL ELSE a.acknowledged_at END,
                acknowledged_by=CASE WHEN c.escalated THEN NULL ELSE a.acknowledged_by END,
                updated_at=t.evaluated_at
            FROM changes c CROSS JOIN ctx t
            WHERE a.tenant_id=t.id AND a.id=c.id AND
                (c.rank IS NULL OR c.severity<>a.severity OR
                 (c.has_evidence AND ROW(c.recorded_quantity,c.observed_quantity,c.last_inspected_at,c.stale)
                    IS DISTINCT FROM ROW(a.recorded_quantity,a.observed_quantity,a.last_inspected_at,a.stale)))
            RETURNING a.id
        )
        INSERT INTO alerts(id,tenant_id,type,variant_id,location_id,batch_id,severity,state,episode,expires_on,
            recorded_quantity,observed_quantity,last_inspected_at,stale,opened_at,updated_at)
        SELECT gen_random_uuid(),t.id,d.type,d.variant_id,d.location_id,d.batch_id,d.severity,'OPEN',
            1+coalesce((SELECT max(h.episode) FROM alerts h WHERE h.tenant_id=t.id AND h.type=d.type AND h.variant_id=d.variant_id
                AND h.location_id=d.location_id AND h.batch_id IS NOT DISTINCT FROM d.batch_id),0),
            d.expires_on,d.recorded_quantity,d.observed_quantity,d.last_inspected_at,d.stale,t.evaluated_at,t.evaluated_at
        FROM desired d CROSS JOIN ctx t WHERE d.rank IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM alerts a WHERE a.tenant_id=t.id AND a.type=d.type AND a.variant_id=d.variant_id
                AND a.location_id=d.location_id AND a.batch_id IS NOT DISTINCT FROM d.batch_id AND a.state<>'RESOLVED'
        )
        """;
    @Override public void reconcile(UUID tenant,UUID variant,Instant now){
        named.update(RECONCILE_SQL,new MapSqlParameterSource().addValue("tenant",tenant)
                .addValue("variant",variant,Types.OTHER).addValue("at",Timestamp.from(now)));
    }
}
