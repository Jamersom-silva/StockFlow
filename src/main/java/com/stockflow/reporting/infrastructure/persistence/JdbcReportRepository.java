package com.stockflow.reporting.infrastructure.persistence;

import com.stockflow.catalog.domain.CatalogData.ImageRef;
import com.stockflow.inventory.domain.Quantity;
import com.stockflow.reporting.application.ReportRepository;
import com.stockflow.reporting.domain.ReportData.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Repository;
import javax.sql.DataSource;
import java.sql.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Projeções somente de leitura, SQL parametrizado e FKs de tenant em todas as junções. */
@Repository
public class JdbcReportRepository implements ReportRepository {
    private final NamedParameterJdbcTemplate jdbc;
    private static final DateTimeFormatter INSTANT=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss XXX");
    public JdbcReportRepository(DataSource source){
        var template=new JdbcTemplate(source);
        template.setQueryTimeout(15);
        this.jdbc=new NamedParameterJdbcTemplate(template);
    }
    private static String str(ResultSet r,String column)throws SQLException{return Objects.toString(r.getString(column),"");}
    private static String qty(ResultSet r,String column)throws SQLException{
        var q=r.getBigDecimal(column);return q==null?"":Quantity.text(q);
    }
    private static String time(ResultSet r,String column,ZoneId zone)throws SQLException{
        var t=r.getTimestamp(column);return t==null?"":INSTANT.format(t.toInstant().atZone(zone));
    }
    private static UUID uuid(ResultSet r,String column)throws SQLException{return r.getObject(column,UUID.class);}
    private static String severity(int rank){
        return switch(rank){case 5->"Vencido";case 4->"Crítico";case 3->"Urgente";case 2->"Atenção";case 1->"Preventivo";default->"Fora da faixa";};
    }
    private static ImageRef image(ResultSet r)throws SQLException{
        UUID id=uuid(r,"image_id");
        return id==null?null:new ImageRef(id,uuid(r,"product_id"),uuid(r,"object_key"),r.getString("mime_type"),r.getInt("size_bytes"),r.getString("checksum"));
    }
    private static Row expiration(ResultSet r,ZoneId z)throws SQLException{
        return new Row(List.of(str(r,"product_name"),str(r,"sku"),str(r,"base_unit"),str(r,"category_name"),str(r,"location_name"),
                str(r,"lot_code"),str(r,"expires_on"),qty(r,"recorded_quantity"),qty(r,"observed_quantity"),time(r,"observed_at",z),
                severity(r.getInt("severity_rank")),r.getTimestamp("observed_at")==null?"Sem conferência":r.getBoolean("stale")?"Sim":"Não",
                r.getBoolean("stock_managed")?(r.getBigDecimal("observed_quantity")==null?"Saldo":"Saldo + observação"):"Observação"),
                uuid(r,"product_id"),image(r));
    }
    private static Row inventory(ResultSet r,ZoneId z)throws SQLException{
        return new Row(List.of(str(r,"product_name"),str(r,"sku"),str(r,"base_unit"),str(r,"category_name"),str(r,"location_name"),
                str(r,"lot_code"),qty(r,"quantity"),time(r,"updated_at",z),r.getBoolean("active")?"Ativo":"Arquivado"),
                uuid(r,"product_id"),null);
    }
    private static Row movement(ResultSet r,ZoneId z)throws SQLException{
        return new Row(List.of(time(r,"occurred_at",z),str(r,"type"),str(r,"movement_id"),str(r,"product_name"),str(r,"sku"),
                str(r,"base_unit"),str(r,"category_name"),str(r,"location_name"),str(r,"lot_code"),qty(r,"reported_delta"),
                qty(r,"quantity_before"),qty(r,"quantity_after"),str(r,"allocation"),str(r,"reason"),str(r,"reverses_movement_id")),
                uuid(r,"product_id"),null);
    }
    private static Row inspection(ResultSet r,ZoneId z)throws SQLException{
        return new Row(List.of(time(r,"observed_at",z),str(r,"inspection_id"),str(r,"product_name"),str(r,"sku"),str(r,"base_unit"),
                str(r,"category_name"),str(r,"location_name"),str(r,"lot_code"),qty(r,"observed_quantity"),
                r.getBoolean("stock_managed")?"Saldo gerenciado":"Sem saldo gerenciado",str(r,"observed_by_user_id"),str(r,"notes")),
                uuid(r,"product_id"),null);
    }

    /*
     * Relatório de validade considera evidência corrente e recalcula urgência pela data civil de emissão,
     * mesmo antes da próxima rodada do scheduler e inclusive fora da faixa preventiva (filtro por validade).
     */
    private static final String EXPIRATIONS="""
        WITH scoped AS (
            SELECT v.id variant_id,p.id product_id,p.name product_name,v.sku,v.base_unit,c.name category_name,
                p.stock_managed,coalesce(e.preventive_days,t.preventive_days) preventive_days,
                coalesce(e.attention_days,t.attention_days) attention_days,coalesce(e.urgent_days,t.urgent_days) urgent_days,
                coalesce(e.critical_days,t.critical_days) critical_days,coalesce(e.stale_days,t.stale_days) stale_days,t.time_zone
            FROM products p JOIN tenants t ON t.id=p.tenant_id
            JOIN variants v ON v.tenant_id=p.tenant_id AND v.product_id=p.id
            LEFT JOIN categories c ON c.tenant_id=p.tenant_id AND c.id=p.category_id
            LEFT JOIN expiration_policies e ON e.tenant_id=p.tenant_id AND e.product_id=p.id
            WHERE p.tenant_id=:tenant AND p.active AND v.active AND p.tracking_mode='EXPIRY'
                AND (CAST(:category AS uuid) IS NULL OR p.category_id=:category)
        ), positions AS (
            SELECT s.* FROM stock_positions s JOIN scoped v ON v.variant_id=s.variant_id
            WHERE s.tenant_id=:tenant AND s.batch_id IS NOT NULL AND (CAST(:location AS uuid) IS NULL OR s.location_id=:location)
        ), observed AS (
            SELECT i.* FROM latest_inspections i JOIN scoped v ON v.variant_id=i.variant_id
            WHERE i.tenant_id=:tenant AND i.batch_id IS NOT NULL AND (CAST(:location AS uuid) IS NULL OR i.location_id=:location)
        ), keys AS (
            SELECT variant_id,location_id,batch_id FROM positions
            UNION SELECT variant_id,location_id,batch_id FROM observed
        )
        SELECT v.*,l.name location_name,b.lot_code,b.expires_on,
            CASE WHEN v.stock_managed THEN coalesce(s.quantity,0) ELSE NULL END recorded_quantity,
            i.observed_quantity,i.observed_at,
            coalesce(CAST(:today AS date)-(i.observed_at AT TIME ZONE v.time_zone)::date>=v.stale_days,false) stale,
            CASE WHEN b.expires_on<CAST(:today AS date) THEN 5
                WHEN b.expires_on-CAST(:today AS date)<=v.critical_days THEN 4
                WHEN b.expires_on-CAST(:today AS date)<=v.urgent_days THEN 3
                WHEN b.expires_on-CAST(:today AS date)<=v.attention_days THEN 2
                WHEN b.expires_on-CAST(:today AS date)<=v.preventive_days THEN 1 ELSE 0 END severity_rank,
            im.id image_id,im.object_key,im.mime_type,im.size_bytes,im.checksum
        FROM keys k JOIN scoped v ON v.variant_id=k.variant_id
        JOIN locations l ON l.tenant_id=:tenant AND l.id=k.location_id AND l.active
        JOIN batches b ON b.tenant_id=:tenant AND b.variant_id=k.variant_id AND b.id=k.batch_id
        LEFT JOIN positions s ON s.variant_id=k.variant_id AND s.location_id=k.location_id AND s.batch_id=k.batch_id
        LEFT JOIN observed i ON i.variant_id=k.variant_id AND i.location_id=k.location_id AND i.batch_id=k.batch_id
        LEFT JOIN product_images im ON im.tenant_id=:tenant AND im.product_id=v.product_id
        WHERE b.expires_on BETWEEN :fromDate AND :toDate AND (coalesce(s.quantity,0)>0 OR coalesce(i.observed_quantity,0)>0)
        ORDER BY b.expires_on,v.product_name,v.sku,l.name,b.id,k.location_id,k.variant_id
        LIMIT :limit
        """;

    private static final String COMMON_COLS="""
        p.id product_id,p.name product_name,v.sku,v.base_unit,c.name category_name,l.name location_name,b.lot_code
        """;
    // As junções compartilham a chave de tenant da linha base; aliases s representam posição ou conferência.
    private static final String ITEM_JOINS="""
        JOIN variants v ON v.tenant_id=s.tenant_id AND v.id=s.variant_id
        JOIN products p ON p.tenant_id=v.tenant_id AND p.id=v.product_id
        LEFT JOIN categories c ON c.tenant_id=p.tenant_id AND c.id=p.category_id
        JOIN locations l ON l.tenant_id=s.tenant_id AND l.id=s.location_id
        LEFT JOIN batches b ON b.tenant_id=s.tenant_id AND b.variant_id=s.variant_id AND b.id=s.batch_id
        """;
    private static final String FILTER="""
        WHERE s.tenant_id=:tenant AND (CAST(:location AS uuid) IS NULL OR s.location_id=:location)
            AND (CAST(:category AS uuid) IS NULL OR p.category_id=:category)
        """;
    private static final String INVENTORY="SELECT "+COMMON_COLS+",s.quantity,s.updated_at,(p.active AND v.active AND l.active) active FROM stock_positions s\n"
            +ITEM_JOINS+FILTER+"ORDER BY p.name,v.sku,l.name,b.lot_code,s.id LIMIT :limit";
    private static String movements(boolean losses){
        // Perda líquida = negativo da variação de estoque só para descarte e reversão de descarte.
        return "SELECT "+COMMON_COLS+",m.id movement_id,m.type,m.reason,m.occurred_at,m.reverses_movement_id,ml.quantity_before,ml.quantity_after,ml.allocation,"
                +(losses?"-ml.delta":"ml.delta")+" reported_delta FROM movement_lines ml\n"
                +"JOIN movements m ON m.tenant_id=ml.tenant_id AND m.id=ml.movement_id\n"
                +"JOIN stock_positions s ON s.tenant_id=ml.tenant_id AND s.id=ml.position_id\n"
                +"LEFT JOIN movements original ON original.tenant_id=m.tenant_id AND original.id=m.reverses_movement_id\n"
                +ITEM_JOINS+FILTER+"AND m.occurred_at>=:fromAt AND m.occurred_at<:toAt\n"
                +(losses?"AND (m.type='DISCARD' OR (m.type='REVERSAL' AND original.type='DISCARD'))\n":"")
                +"ORDER BY m.occurred_at DESC,m.id,ml.line_no LIMIT :limit";
    }
    private static final String INSPECTIONS="SELECT "+COMMON_COLS+",s.id inspection_id,s.observed_at,s.observed_quantity,s.stock_managed,s.observed_by_user_id,s.notes FROM inspections s\n"
            +ITEM_JOINS+FILTER+"AND s.observed_at>=:fromAt AND s.observed_at<:toAt ORDER BY s.observed_at DESC,s.sequence_no DESC LIMIT :limit";

    @Override public List<Row> rows(UUID tenant,Kind kind,Filter f,LocalDate today,Instant from,Instant toExclusive,ZoneId zone,int limit){
        var params=new MapSqlParameterSource().addValue("tenant",tenant)
                .addValue("location",f.locationId(),Types.OTHER).addValue("category",f.categoryId(),Types.OTHER)
                .addValue("fromDate",f.from()).addValue("toDate",f.to()).addValue("today",today)
                .addValue("fromAt",from==null?null:Timestamp.from(from)).addValue("toAt",toExclusive==null?null:Timestamp.from(toExclusive))
                .addValue("limit",limit);
        return switch(kind){
            case EXPIRATIONS->jdbc.query(EXPIRATIONS,params,(r,n)->expiration(r,zone));
            case INVENTORY->jdbc.query(INVENTORY,params,(r,n)->inventory(r,zone));
            case MOVEMENTS->jdbc.query(movements(false),params,(r,n)->movement(r,zone));
            case LOSSES->jdbc.query(movements(true),params,(r,n)->movement(r,zone));
            case INSPECTIONS->jdbc.query(INSPECTIONS,params,(r,n)->inspection(r,zone));
        };
    }
}
