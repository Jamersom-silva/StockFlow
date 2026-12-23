package com.stockflow.identity.application;

import com.stockflow.identity.domain.IdentityData.*;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.identity.domain.Role;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.stockflow.expiration.application.AlertEvaluator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Locale;
import java.util.UUID;

/**
 * Casos de uso da identidade. Toda operação de escrita serializa a empresa antes de
 * reler associação, convite ou refresh token. A autorização efetiva é sempre do banco.
 */
@Service
public class IdentityService {
    private final IdentityRepository repo;
    private final PasswordEncoder passwords;
    private final AccessTokenIssuer jwt;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final AlertEvaluator alerts;
    private final String dummyHash;
    private static final Duration REFRESH_TTL = Duration.ofDays(7);
    private static final Duration INVITE_TTL = Duration.ofHours(24);

    public IdentityService(IdentityRepository repo, PasswordEncoder passwords, AccessTokenIssuer jwt,
                           PlatformTransactionManager manager, Clock clock, AlertEvaluator alerts) {
        this.repo=repo; this.passwords=passwords; this.jwt=jwt; this.clock=clock; this.alerts=alerts;
        this.transactions=new TransactionTemplate(manager);
        // Evita caminho rápido perceptível quando o e-mail não existe.
        this.dummyHash=passwords.encode(OpaqueTokens.generate());
    }

    public static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
    private static String companyName(String value) {
        if(value==null || value.isBlank() || value.length()>160) throw IdentityFailure.validation("Nome da empresa inválido.");
        return value.strip();
    }
    private static String timeZone(String value) {
        if(value==null || value.length()>80 || !ZoneId.getAvailableZoneIds().contains(value)) {
            throw IdentityFailure.validation("Informe um fuso horário IANA válido.");
        }
        return value;
    }
    private static void requireNewPassword(String value) {
        if(value==null || value.length()<12 || value.length()>1024 || value.isBlank())
            throw IdentityFailure.validation("A senha nova deve ter entre 12 e 1024 caracteres.");
    }
    private static void page(int page,int size) {
        if(page<0 || size<1 || size>100) throw IdentityFailure.validation("Paginação inválida.");
    }
    private Instant now() { return clock.instant(); }

    /** Identidade vigente: usada pelo conversor de JWT e por serviços futuros. */
    public IdentityPrincipal current(UUID companyId,UUID userId) {
        return repo.activeIdentity(companyId,userId).orElseThrow(IdentityFailure::invalidCredential);
    }

    private IdentityPrincipal lockAndAuthorize(IdentityPrincipal actor, Role... allowed) {
        if(!repo.lockCompany(actor.companyId())) throw IdentityFailure.invalidCredential();
        var current=current(actor.companyId(),actor.userId());
        if(current.authVersion()!=actor.authVersion()) throw IdentityFailure.invalidCredential();
        for(Role role:allowed) if(current.role()==role) return current;
        throw IdentityFailure.forbidden();
    }

    // Credenciais são comprovadas mesmo quando a conta não existe; nunca retornar motivo específico do login.
    private Account verifyAccount(String email,String password) {
        var account=repo.account(email);
        boolean matches=passwords.matches(password,account.map(Account::passwordHash).orElse(dummyHash));
        if(account.isEmpty() || !matches || !account.get().active()) throw IdentityFailure.invalidCredential();
        return account.get();
    }

    private Account createOrVerifyAccount(String email,String password) {
        if(repo.account(email).isEmpty()) {
            requireNewPassword(password);
            repo.insertAccount(UUID.randomUUID(),email,passwords.encode(password));
        }
        // Se outro tenant cadastrou o mesmo e-mail em paralelo, exigir a senha da conta vencedora.
        return verifyAccount(email,password);
    }

    /** Provisionamento local explícito, não exposto por HTTP. */
    @Transactional
    public Company provision(UUID companyId,String name,String zone,String email,String password,String requestId) {
        name=companyName(name); zone=timeZone(zone); email=normalizeEmail(email);
        var company=new Company(companyId,name,zone,ExpirationPolicy.defaults(),true,true);
        if(!repo.insertCompany(company)) throw IdentityFailure.conflict("COMPANY_EXISTS","Empresa já provisionada.");
        var owner=createOrVerifyAccount(email,password);
        repo.insertMembership(companyId,owner.id(),Role.OWNER);
        repo.audit(companyId,"SYSTEM",null,"COMPANY_PROVISIONED","COMPANY",companyId,requestId,now());
        return company;
    }

    @Transactional
    public Tokens login(String email,String password,UUID companyId,String requestId) {
        // Verificação de senha ocorre antes de travar o tenant para limitar retenção do lock.
        var account=verifyAccount(normalizeEmail(email),password);
        if(!repo.lockCompany(companyId)) throw IdentityFailure.invalidCredential();
        var principal=current(companyId,account.id());
        var now=now();
        var tokens=newSession(principal,UUID.randomUUID(),now.plus(REFRESH_TTL));
        audit(principal,"LOGIN","USER",principal.userId(),requestId,now);
        return tokens;
    }

    private Tokens newSession(IdentityPrincipal principal,UUID familyId,Instant expiresAt) {
        var raw=OpaqueTokens.generate();
        repo.insertSession(new Session(UUID.randomUUID(),principal.companyId(),principal.userId(),familyId,
                expiresAt,null,null),OpaqueTokens.digest(raw));
        return new Tokens(jwt.issue(principal),raw,"Bearer",jwt.expiresInSeconds());
    }

    /** Replay de refresh revoga toda a família e precisa COMMITAR antes de retornar 401. */
    public Tokens refresh(String raw,String requestId) {
        var digest=OpaqueTokens.requireDigest(raw);
        Tokens result=transactions.execute(status->{
            var initial=repo.session(digest).orElse(null);
            if(initial==null || !repo.lockCompany(initial.companyId())) return null;
            var session=repo.session(digest).orElseThrow(IdentityFailure::invalidCredential);
            var now=now();
            if(session.rotatedAt()!=null) {
                repo.revokeFamily(session.companyId(),session.familyId(),now);
                repo.audit(session.companyId(),"USER",session.userId(),"REFRESH_REPLAY","SESSION",
                        session.familyId(),requestId,now);
                return null;
            }
            if(session.revokedAt()!=null || !session.expiresAt().isAfter(now)) return null;
            var principal=repo.activeIdentity(session.companyId(),session.userId()).orElse(null);
            if(principal==null) {
                repo.revokeFamily(session.companyId(),session.familyId(),now);
                return null;
            }
            repo.rotateSession(session.companyId(),session.id(),now);
            // Prazo absoluto de sete dias por família: não prolongar a sessão indefinidamente.
            var tokens=newSession(principal,session.familyId(),session.expiresAt());
            audit(principal,"REFRESH","SESSION",session.familyId(),requestId,now);
            return tokens;
        });
        if(result==null) throw IdentityFailure.invalidCredential();
        return result;
    }

    @Transactional
    public void logout(String raw,String requestId) {
        // Logout idempotente: não revela se uma credencial desconhecida já existe.
        if(raw==null || !raw.matches("[A-Za-z0-9_-]{43}")) return;
        var initial=repo.session(OpaqueTokens.digest(raw)).orElse(null);
        if(initial==null || !repo.lockCompany(initial.companyId())) return;
        var now=now();
        repo.revokeFamily(initial.companyId(),initial.familyId(),now);
        repo.audit(initial.companyId(),"USER",initial.userId(),"LOGOUT","SESSION",initial.familyId(),requestId,now);
    }

    public Company company(IdentityPrincipal actor) {
        return repo.company(actor.companyId()).orElseThrow(IdentityFailure::notFound);
    }

    @Transactional
    public Company patchCompany(IdentityPrincipal actor,String name,String zone,ExpirationPolicy policy,Boolean alerts,String requestId) {
        actor=lockAndAuthorize(actor,Role.OWNER);
        var old=company(actor);
        var next=new Company(old.id(),name==null?old.name():companyName(name),zone==null?old.timeZone():timeZone(zone),
                policy==null?old.defaultExpirationPolicy():policy,alerts==null?old.stockAlertEnabled():alerts,old.active());
        if(!next.defaultExpirationPolicy().valid()) throw IdentityFailure.validation("Limites de validade devem ser não negativos e estritamente decrescentes.");
        repo.updateCompany(next);
        // Fuso, limites padrão e chave de estoque mínimo alteram a evidência dos alertas.
        this.alerts.reconcile(next.id(),null);
        audit(actor,"COMPANY_UPDATED","COMPANY",next.id(),requestId,now());
        return next;
    }

    public Page<Membership> memberships(IdentityPrincipal actor,int page,int size) {
        if(actor.role()!=Role.OWNER) throw IdentityFailure.forbidden();
        page(page,size);
        return repo.memberships(actor.companyId(),page,size);
    }

    @Transactional
    public Membership patchMembership(IdentityPrincipal actor,UUID target,Role role,Boolean active,String requestId) {
        actor=lockAndAuthorize(actor,Role.OWNER);
        var old=repo.membership(actor.companyId(),target).orElseThrow(IdentityFailure::notFound);
        var newRole=role==null?old.role():role;
        boolean newActive=active==null?old.active():active;
        // Invariante protegida pelo lock de tenant, inclusive em rebaixamentos simultâneos de OWNERS.
        if(old.role()==Role.OWNER && old.active() && (!newActive || newRole!=Role.OWNER) && repo.activeOwners(actor.companyId())<=1)
            throw IdentityFailure.conflict("LAST_OWNER","A empresa deve manter pelo menos um OWNER ativo.");
        repo.updateMembership(actor.companyId(),target,newRole,newActive);
        if(!newActive || old.role()!=newRole) {
            repo.revokeMembershipSessions(actor.companyId(),target,now());
            // A aceitação de convites sempre revalida o papel atual de quem os emitiu.
        }
        audit(actor,"MEMBERSHIP_UPDATED","USER",target,requestId,now());
        return repo.membership(actor.companyId(),target).orElseThrow(IdentityFailure::notFound);
    }

    @Transactional
    public InviteIssued invite(IdentityPrincipal actor,String email,Role role,String requestId) {
        actor=lockAndAuthorize(actor,Role.OWNER);
        email=normalizeEmail(email);
        var existing=repo.account(email);
        if(existing.isPresent() && repo.membership(actor.companyId(),existing.get().id()).isPresent())
            throw IdentityFailure.conflict("MEMBERSHIP_EXISTS","Já há associação para este e-mail nesta empresa; altere a associação existente.");
        var now=now();
        repo.cancelPendingInvitations(actor.companyId(),email,now);
        var token=OpaqueTokens.generate();
        var invite=new Invitation(UUID.randomUUID(),actor.companyId(),email,role,now.plus(INVITE_TTL),null,actor.userId());
        repo.insertInvitation(invite,OpaqueTokens.digest(token));
        audit(actor,"INVITATION_ISSUED","INVITATION",invite.id(),requestId,now);
        return new InviteIssued(invite.id(),email,role,invite.expiresAt(),token);
    }

    @Transactional
    public void acceptInvitation(String token,String password,String requestId) {
        var digest=OpaqueTokens.requireDigest(token);
        var initial=repo.invitation(digest).orElseThrow(IdentityFailure::invalidCredential);
        if(!repo.lockCompany(initial.companyId())) throw IdentityFailure.invalidCredential();
        var invitation=repo.invitation(digest).orElseThrow(IdentityFailure::invalidCredential);
        var now=now();
        if(invitation.usedAt()!=null || !invitation.expiresAt().isAfter(now)) throw IdentityFailure.invalidCredential();
        var inviter=repo.activeIdentity(invitation.companyId(),invitation.createdBy()).orElse(null);
        if(inviter==null || inviter.role()!=Role.OWNER) throw IdentityFailure.invalidCredential();
        // Conta já existente precisa provar a senha atual; convite não redefine credencial global.
        var account=createOrVerifyAccount(invitation.email(),password);
        if(repo.membership(invitation.companyId(),account.id()).isPresent())
            throw IdentityFailure.conflict("MEMBERSHIP_EXISTS","A associação já existe.");
        repo.insertMembership(invitation.companyId(),account.id(),invitation.role());
        repo.useInvitation(invitation.companyId(),invitation.id(),now);
        repo.audit(invitation.companyId(),"USER",account.id(),"INVITATION_ACCEPTED","INVITATION",invitation.id(),requestId,now);
    }

    public Page<AuditEvent> audits(IdentityPrincipal actor,int page,int size,Instant from,Instant to,String action) {
        if(actor.role()!=Role.OWNER && actor.role()!=Role.MANAGER) throw IdentityFailure.forbidden();
        page(page,size);
        if(from!=null && to!=null && from.isAfter(to)) throw IdentityFailure.validation("Intervalo de auditoria inválido.");
        return repo.audits(actor.companyId(),page,size,from,to,action);
    }

    private void audit(IdentityPrincipal actor,String action,String type,UUID id,String request,Instant now) {
        repo.audit(actor.companyId(),"USER",actor.userId(),action,type,id,request,now);
    }
}
