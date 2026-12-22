package com.stockflow.identity.infrastructure.persistence;

import com.stockflow.identity.application.IdentityRepository;
import com.stockflow.identity.domain.IdentityData.*;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.identity.domain.Role;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Adaptador PostgreSQL. Consultas tenant-scoped incluem a empresa em toda busca
 * de associação, atualização, paginação e auditoria. Busca por digest só localiza
 * a sessão/convite cuja identidade será novamente validada após o lock.
 */
@Repository
public class JdbcIdentityRepository implements IdentityRepository {
    private final JdbcTemplate jdbc;

    public JdbcIdentityRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private <T> Optional<T> one(String sql, RowMapper<T> mapper, Object... args) {
        return jdbc.query(sql, mapper, args).stream().findFirst();
    }

    private static Instant instant(java.sql.ResultSet r, String field) throws java.sql.SQLException {
        var value = r.getObject(field, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static final RowMapper<Account> ACCOUNT = (r, n) -> new Account(
            r.getObject("id", UUID.class), r.getString("email_normalized"), r.getString("password_hash"), r.getBoolean("active"));
    private static final RowMapper<Membership> MEMBER = (r, n) -> new Membership(
            r.getObject("user_id", UUID.class), r.getString("email_normalized"), Role.valueOf(r.getString("role")), r.getBoolean("active"));
    private static final RowMapper<Company> COMPANY = (r, n) -> new Company(
            r.getObject("id", UUID.class), r.getString("name"), r.getString("time_zone"),
            new ExpirationPolicy(r.getInt("preventive_days"), r.getInt("attention_days"), r.getInt("urgent_days"), r.getInt("critical_days"), r.getInt("stale_days")),
            r.getBoolean("stock_alert_enabled"), r.getBoolean("active"));

    @Override public Optional<Account> account(String email) {
        return one("SELECT id,email_normalized,password_hash,active FROM user_accounts WHERE email_normalized=?", ACCOUNT, email);
    }
    @Override public boolean insertAccount(UUID id, String email, String hash) {
        // ON CONFLICT evita abortar a transação em convites concorrentes de empresas diferentes.
        return jdbc.update("INSERT INTO user_accounts(id,email_normalized,password_hash) VALUES (?,?,?) ON CONFLICT(email_normalized) DO NOTHING", id,email,hash)==1;
    }
    @Override public boolean insertCompany(Company c) {
        return jdbc.update("INSERT INTO tenants(id,name,time_zone) VALUES (?,?,?) ON CONFLICT(id) DO NOTHING",c.id(),c.name(),c.timeZone())==1;
    }
    @Override public Optional<Company> company(UUID companyId) {
        return one("SELECT * FROM tenants WHERE id=?", COMPANY, companyId);
    }
    @Override public boolean lockCompany(UUID companyId) {
        // Todos os comandos da identidade lockam o tenant antes de alterar membros/tokens.
        return one("SELECT id FROM tenants WHERE id=? AND active FOR UPDATE", (r,n)->r.getObject(1,UUID.class),companyId).isPresent();
    }
    @Override public void updateCompany(Company c) {
        var p=c.defaultExpirationPolicy();
        jdbc.update("UPDATE tenants SET name=?,time_zone=?,stock_alert_enabled=?,preventive_days=?,attention_days=?,urgent_days=?,critical_days=?,stale_days=? WHERE id=?",
                c.name(),c.timeZone(),c.stockAlertEnabled(),p.preventiveDays(),p.attentionDays(),p.urgentDays(),p.criticalDays(),p.staleDays(),c.id());
    }

    @Override public Optional<IdentityPrincipal> activeIdentity(UUID companyId, UUID userId) {
        return one("""
                SELECT m.user_id,m.tenant_id,m.role,u.email_normalized,m.auth_version
                FROM memberships m JOIN tenants t ON t.id=m.tenant_id JOIN user_accounts u ON u.id=m.user_id
                WHERE m.tenant_id=? AND m.user_id=? AND m.active AND t.active AND u.active
                """, (r,n)->new IdentityPrincipal(r.getObject("user_id",UUID.class),r.getObject("tenant_id",UUID.class),
                Role.valueOf(r.getString("role")),r.getString("email_normalized"),r.getLong("auth_version")),companyId,userId);
    }
    @Override public Optional<Membership> membership(UUID companyId, UUID userId) {
        return one("SELECT m.user_id,u.email_normalized,m.role,m.active FROM memberships m JOIN user_accounts u ON u.id=m.user_id WHERE m.tenant_id=? AND m.user_id=?",MEMBER,companyId,userId);
    }
    @Override public void insertMembership(UUID companyId, UUID userId, Role role) {
        jdbc.update("INSERT INTO memberships(tenant_id,user_id,role) VALUES (?,?,?)",companyId,userId,role.name());
    }
    @Override public void updateMembership(UUID companyId, UUID userId, Role role, boolean active) {
        jdbc.update("UPDATE memberships SET role=?,auth_version=auth_version+CASE WHEN active<>? THEN 1 ELSE 0 END,active=? WHERE tenant_id=? AND user_id=?",role.name(),active,active,companyId,userId);
    }
    @Override public long activeOwners(UUID companyId) {
        return jdbc.queryForObject("SELECT count(*) FROM memberships m JOIN user_accounts u ON u.id=m.user_id WHERE m.tenant_id=? AND m.role='OWNER' AND m.active AND u.active",Long.class,companyId);
    }
    @Override public Page<Membership> memberships(UUID companyId,int page,int size) {
        var rows=jdbc.query("SELECT m.user_id,u.email_normalized,m.role,m.active FROM memberships m JOIN user_accounts u ON u.id=m.user_id WHERE m.tenant_id=? ORDER BY u.email_normalized,m.user_id LIMIT ? OFFSET ?",MEMBER,companyId,size,(long)page*size);
        long total=jdbc.queryForObject("SELECT count(*) FROM memberships WHERE tenant_id=?",Long.class,companyId);
        return new Page<>(rows,page,size,total);
    }

    @Override public void insertInvitation(Invitation i,String digest) {
        jdbc.update("INSERT INTO membership_invitations(id,tenant_id,email_normalized,role,token_hash,expires_at,created_by_user_id) VALUES (?,?,?,?,?,?,?)",
                i.id(),i.companyId(),i.email(),i.role().name(),digest,Timestamp.from(i.expiresAt()),i.createdBy());
    }
    @Override public Optional<Invitation> invitation(String digest) {
        return one("SELECT id,tenant_id,email_normalized,role,expires_at,used_at,created_by_user_id FROM membership_invitations WHERE token_hash=?",
                (r,n)->new Invitation(r.getObject("id",UUID.class),r.getObject("tenant_id",UUID.class),r.getString("email_normalized"),
                        Role.valueOf(r.getString("role")),instant(r,"expires_at"),instant(r,"used_at"),r.getObject("created_by_user_id",UUID.class)),digest);
    }
    @Override public void useInvitation(UUID companyId,UUID id,Instant now) {
        jdbc.update("UPDATE membership_invitations SET used_at=? WHERE tenant_id=? AND id=? AND used_at IS NULL",Timestamp.from(now),companyId,id);
    }
    @Override public void cancelPendingInvitations(UUID companyId,String email,Instant now) {
        jdbc.update("UPDATE membership_invitations SET used_at=? WHERE tenant_id=? AND email_normalized=? AND used_at IS NULL",Timestamp.from(now),companyId,email);
    }
    @Override public void insertSession(Session s,String digest) {
        jdbc.update("INSERT INTO refresh_sessions(id,tenant_id,user_id,family_id,token_hash,expires_at) VALUES (?,?,?,?,?,?)",
                s.id(),s.companyId(),s.userId(),s.familyId(),digest,Timestamp.from(s.expiresAt()));
    }
    @Override public Optional<Session> session(String digest) {
        return one("SELECT id,tenant_id,user_id,family_id,expires_at,revoked_at,rotated_at FROM refresh_sessions WHERE token_hash=?",
                (r,n)->new Session(r.getObject("id",UUID.class),r.getObject("tenant_id",UUID.class),r.getObject("user_id",UUID.class),
                        r.getObject("family_id",UUID.class),instant(r,"expires_at"),instant(r,"revoked_at"),instant(r,"rotated_at")),digest);
    }
    @Override public void rotateSession(UUID companyId,UUID sessionId,Instant now) {
        jdbc.update("UPDATE refresh_sessions SET rotated_at=?,revoked_at=? WHERE tenant_id=? AND id=? AND revoked_at IS NULL",
                Timestamp.from(now),Timestamp.from(now),companyId,sessionId);
    }
    @Override public void revokeFamily(UUID companyId,UUID familyId,Instant now) {
        jdbc.update("UPDATE refresh_sessions SET revoked_at=COALESCE(revoked_at,?) WHERE tenant_id=? AND family_id=?",
                Timestamp.from(now),companyId,familyId);
    }
    @Override public void revokeMembershipSessions(UUID companyId,UUID userId,Instant now) {
        jdbc.update("UPDATE refresh_sessions SET revoked_at=COALESCE(revoked_at,?) WHERE tenant_id=? AND user_id=?",
                Timestamp.from(now),companyId,userId);
    }

    @Override public void audit(UUID companyId,String actorType,UUID actorId,String action,
                                String resourceType,UUID resourceId,String requestId,Instant now) {
        // Lista fixa de campos auditáveis; não há serialização de argumentos sensíveis.
        jdbc.update("INSERT INTO audit_events(id,tenant_id,actor_type,actor_id,action,resource_type,resource_id,request_id,occurred_at) VALUES (?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID(),companyId,actorType,actorId,action,resourceType,resourceId,requestId,Timestamp.from(now));
    }
    @Override public Page<AuditEvent> audits(UUID companyId,int page,int size,Instant from,Instant to,String action) {
        var where=new StringBuilder(" WHERE tenant_id=?");
        var args=new java.util.ArrayList<Object>();args.add(companyId);
        if(from!=null){where.append(" AND occurred_at>=?");args.add(Timestamp.from(from));}
        if(to!=null){where.append(" AND occurred_at<=?");args.add(Timestamp.from(to));}
        if(action!=null){where.append(" AND action=?");args.add(action);}
        long count=jdbc.queryForObject("SELECT count(*) FROM audit_events"+where,Long.class,args.toArray());
        args.add(size);args.add((long)page*size);
        var rows=jdbc.query("SELECT id,actor_type,actor_id,action,resource_type,resource_id,request_id,occurred_at FROM audit_events"+where+" ORDER BY occurred_at DESC,id DESC LIMIT ? OFFSET ?",
                (r,n)->new AuditEvent(r.getObject("id",UUID.class),r.getString("actor_type"),r.getObject("actor_id",UUID.class),
                        r.getString("action"),r.getString("resource_type"),r.getObject("resource_id",UUID.class),
                        r.getString("request_id"),instant(r,"occurred_at"),Map.of()),args.toArray());
        return new Page<>(rows,page,size,count);
    }
}
