package com.stockflow.integration.infrastructure.persistence;

import com.stockflow.integration.application.IntegrationRepository;
import com.stockflow.integration.domain.IntegrationData.*;
import com.stockflow.inventory.domain.InventoryData.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/** SQL parametrizado. O único lookup global é pelo identificador público da credencial. */
@Repository
public class JdbcIntegrationRepository implements IntegrationRepository {
    private final JdbcTemplate jdbc;
    public JdbcIntegrationRepository(JdbcTemplate jdbc){this.jdbc=jdbc;}
    private <T> Optional<T> one(String sql,RowMapper<T> mapper,Object... args){return jdbc.query(sql,mapper,args).stream().findFirst();}
    private static UUID uuid(ResultSet r,String col)throws SQLException{return r.getObject(col,UUID.class);}
    private static Instant time(ResultSet r,String col)throws SQLException{
        var ts=r.getTimestamp(col);return ts==null?null:ts.toInstant();
    }
    private static List<String> scopes(ResultSet r)throws SQLException{return List.of((String[])r.getArray("scopes").getArray());}
    private static final RowMapper<Credential> CREDENTIAL=(r,n)->new Credential(
            new Principal(uuid(r,"tenant_id"),uuid(r,"api_key_id"),uuid(r,"id"),Set.copyOf(scopes(r))),
            r.getString("secret_hash"),time(r,"expires_at"),time(r,"revoked_at"),r.getBoolean("active"));
    private static final RowMapper<KeyMetadata> KEY=(r,n)->new KeyMetadata(uuid(r,"id"),r.getString("label"),scopes(r),time(r,"expires_at"),time(r,"revoked_at"));
    private static final RowMapper<Event> EVENT=(r,n)->new Event(uuid(r,"id"),r.getString("external_id"),EventType.valueOf(r.getString("event_type")),
            uuid(r,"location_id"),uuid(r,"original_id"),r.getString("request_hash"),time(r,"accepted_at"));
    private static final String KEYS="""
        SELECT k.id,k.label,k.scopes,c.expires_at,c.revoked_at FROM api_keys k
        JOIN LATERAL (SELECT expires_at,revoked_at FROM api_key_credentials c
          WHERE c.tenant_id=k.tenant_id AND c.api_key_id=k.id
          ORDER BY version DESC LIMIT 1) c ON true
        """;
    @Override public Optional<Credential> credential(UUID id){
        return one("""
            SELECT c.*,k.scopes,(k.active AND t.active) active FROM api_key_credentials c
            JOIN api_keys k ON k.tenant_id=c.tenant_id AND k.id=c.api_key_id
            JOIN tenants t ON t.id=k.tenant_id WHERE c.id=?
            """,CREDENTIAL,id);
    }
    @Override public Optional<KeyMetadata> key(UUID tenant,UUID id){return one(KEYS+" WHERE k.tenant_id=? AND k.id=?",KEY,tenant,id);}
    @Override public Page<KeyMetadata> keys(UUID tenant,int p,int s){
        return new Page<>(jdbc.query(KEYS+" WHERE k.tenant_id=? ORDER BY k.created_at DESC,k.id LIMIT ? OFFSET ?",KEY,tenant,s,(long)p*s),
                p,s,jdbc.queryForObject("SELECT count(*) FROM api_keys WHERE tenant_id=?",Long.class,tenant));
    }
    @Override public void insertKey(UUID t,UUID user,UUID id,String label,List<String> scopes){
        jdbc.update("INSERT INTO api_keys(id,tenant_id,label,scopes,created_by_user_id) VALUES (?,?,?,string_to_array(?,','),?)",id,t,label,String.join(",",scopes),user);
    }
    @Override public void insertCredential(UUID t,UUID id,UUID credential,String digest,Instant now,Instant expires){
        jdbc.update("INSERT INTO api_key_credentials(id,tenant_id,api_key_id,secret_hash,created_at,expires_at,version) VALUES (?,?,?,?,?,?, (SELECT coalesce(max(version),0)+1 FROM api_key_credentials WHERE tenant_id=? AND api_key_id=?))",
                credential,t,id,digest,Timestamp.from(now),Timestamp.from(expires),t,id);
    }
    @Override public void revokeCurrent(UUID t,UUID id,Instant now){
        jdbc.update("UPDATE api_key_credentials SET revoked_at=? WHERE tenant_id=? AND api_key_id=? AND revoked_at IS NULL",Timestamp.from(now),t,id);
    }
    @Override public void disable(UUID t,UUID id){jdbc.update("UPDATE api_keys SET active=false WHERE tenant_id=? AND id=?",t,id);}
    @Override public void audit(UUID t,UUID actor,boolean integration,String action,String resource,UUID id,String request){
        jdbc.update("INSERT INTO audit_events(id,tenant_id,actor_type,actor_id,action,resource_type,resource_id,request_id,occurred_at) VALUES (?,?,?,?,?,?,?,?,now())",
                UUID.randomUUID(),t,integration?"INTEGRATION":"USER",actor,action,resource,id,request);
    }
    @Override public Optional<Event> event(UUID t,UUID i,String external){return one("SELECT * FROM external_events WHERE tenant_id=? AND integration_id=? AND external_id=?",EVENT,t,i,external);}
    @Override public Optional<Event> retry(UUID t,UUID i,UUID retry){return one("""
        SELECT e.* FROM external_event_retries r JOIN external_events e ON e.tenant_id=r.tenant_id AND e.integration_id=r.integration_id AND e.id=r.event_id
        WHERE r.tenant_id=? AND r.integration_id=? AND r.idempotency_key=?
        """,EVENT,t,i,retry);}
    @Override public List<EventMovement> movements(UUID t,UUID i,UUID e){
        return jdbc.query("SELECT movement_id,sku FROM external_event_movements WHERE tenant_id=? AND integration_id=? AND event_id=? ORDER BY line_no",
                (r,n)->new EventMovement(uuid(r,"movement_id"),r.getString("sku")),t,i,e);
    }
    @Override public void insertEvent(UUID t,UUID i,Event e,List<EventMovement> movements){
        jdbc.update("INSERT INTO external_events(id,tenant_id,integration_id,external_id,event_type,location_id,original_id,request_hash,accepted_at) VALUES (?,?,?,?,?,?,?,?,?)",
                e.id(),t,i,e.externalId(),e.type().name(),e.locationId(),e.originalId(),e.hash(),Timestamp.from(e.acceptedAt()));
        int line=0;
        for(var m:movements)jdbc.update("INSERT INTO external_event_movements(tenant_id,integration_id,event_id,line_no,movement_id,sku) VALUES (?,?,?,?,?,?)",t,i,e.id(),++line,m.movementId(),m.sku());
    }
    @Override public void saveRetry(UUID t,UUID i,UUID retry,UUID event){
        jdbc.update("INSERT INTO external_event_retries(tenant_id,integration_id,idempotency_key,event_id) VALUES (?,?,?,?)",t,i,retry,event);
    }
}
