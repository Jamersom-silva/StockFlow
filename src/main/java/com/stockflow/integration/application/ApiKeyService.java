package com.stockflow.integration.application;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.application.IdentityService;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.identity.domain.Role;
import com.stockflow.identity.infrastructure.security.AuthRateLimiter;
import com.stockflow.integration.domain.IntegrationData.*;
import com.stockflow.integration.domain.IntegrationData;
import com.stockflow.inventory.application.InventoryRepository;
import com.stockflow.inventory.domain.InventoryData.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Gestão por OWNER; autenticação e autorização são revalidadas sem confiar em claim informado pelo cliente. */
@Service
@Transactional
public class ApiKeyService {
    private final IntegrationRepository repo;
    private final InventoryRepository inventory;
    private final IdentityService identities;
    private final ApiKeyCrypto crypto;
    private final Clock clock;
    private final AuthRateLimiter invalidAttempts;
    private final AuthRateLimiter peers;
    private final AuthRateLimiter requests;
    public ApiKeyService(IntegrationRepository repo,InventoryRepository inventory,IdentityService identities,ApiKeyCrypto crypto,Clock clock){
        this.repo=repo;this.inventory=inventory;this.identities=identities;this.crypto=crypto;this.clock=clock;
        invalidAttempts=new AuthRateLimiter(clock);requests=new AuthRateLimiter(clock);peers=new AuthRateLimiter(clock);
    }
    private Instant now(){return clock.instant().truncatedTo(ChronoUnit.MICROS);}
    private UUID owner(IdentityPrincipal actor,boolean write){
        UUID t=actor.companyId();
        inventory.lockTenant(t,write).orElseThrow(IdentityFailure::invalidCredential);
        var current=identities.current(t,actor.userId());
        if(current.authVersion()!=actor.authVersion())throw IdentityFailure.invalidCredential();
        if(current.role()!=Role.OWNER)throw IdentityFailure.forbidden();
        return t;
    }
    private void valid(Credential c){
        if(!c.active() || c.revokedAt()!=null || !c.expiresAt().isAfter(now()))throw IdentityFailure.invalidCredential();
    }
    // O filtro autentica antes de autorizar a rota; não persiste o segredo nem cria usuário artificial.
    public Principal authenticate(String raw,String peer){
        peers.check("peer:"+peer,3000);
        try {
            var c=repo.credential(crypto.publicId(raw)).orElseThrow(IdentityFailure::invalidCredential);
            if(!crypto.matches(raw,c.digest()))throw IdentityFailure.invalidCredential();
            valid(c);
            requests.check(c.principal().companyId()+":"+c.principal().integrationId(),600);
            return c.principal();
        }catch(IdentityFailure e){
            if(e.status()==401)invalidAttempts.check("peer:"+peer,60);
            throw e;
        }
    }
    // Invocar dentro da transação de negócio: a revogação e cada operação disputam a mesma trava.
    public ZoneId require(Principal actor,String scope,boolean write){
        String zone=inventory.lockTenant(actor.companyId(),write).orElseThrow(IdentityFailure::invalidCredential);
        var c=repo.credential(actor.credentialId()).orElseThrow(IdentityFailure::invalidCredential);
        if(!c.principal().companyId().equals(actor.companyId()) || !c.principal().integrationId().equals(actor.integrationId()))
            throw IdentityFailure.invalidCredential();
        valid(c);
        if(!c.principal().scopes().contains(scope))throw IdentityFailure.forbidden();
        return ZoneId.of(zone);
    }
    private static String label(String s){
        if(s==null || s.isBlank() || s.length()>100)throw IdentityFailure.validation("Nome de integração inválido.");
        return s.strip();
    }
    private static List<String> scopes(List<String> s){
        if(s==null || s.isEmpty() || s.size()>6 || s.stream().anyMatch(x->x==null || !IntegrationData.SCOPES.contains(x)) || new HashSet<>(s).size()!=s.size())
            throw IdentityFailure.validation("Escopos inválidos ou repetidos.");
        return s.stream().sorted().toList();
    }
    private Instant expiry(Instant expires,Instant now){
        if(expires!=null)expires=expires.truncatedTo(ChronoUnit.MICROS);
        if(expires==null || !expires.isAfter(now) || expires.isAfter(now.plus(366,ChronoUnit.DAYS)))
            throw IdentityFailure.validation("Expiração deve estar no futuro, até 366 dias.");
        return expires.truncatedTo(ChronoUnit.MICROS);
    }
    private KeyMetadata key(UUID t,UUID id){return repo.key(t,id).orElseThrow(IdentityFailure::notFound);}
    private KeyIssued issue(UUID t,UUID id,Instant now,Instant expires){
        UUID credential=UUID.randomUUID();
        String raw=crypto.generate(credential);
        repo.insertCredential(t,id,credential,crypto.digest(raw),now,expires);
        return new KeyIssued(key(t,id),raw);
    }
    public KeyIssued create(IdentityPrincipal actor,KeyInput input,String request){
        UUID t=owner(actor,true);Instant now=now();Instant expires=expiry(input.expiresAt(),now);
        UUID id=UUID.randomUUID();repo.insertKey(t,actor.userId(),id,label(input.label()),scopes(input.scopes()));
        var issued=issue(t,id,now,expires);repo.audit(t,actor.userId(),false,"API_KEY_CREATED","API_KEY",id,request);return issued;
    }
    public KeyMetadata get(IdentityPrincipal actor,UUID id){return key(owner(actor,false),id);}
    public Page<KeyMetadata> list(IdentityPrincipal actor,int p,int s){
        UUID t=owner(actor,false);
        if(p<0 || s<1 || s>100)throw IdentityFailure.validation("Paginação inválida.");
        return repo.keys(t,p,s);
    }
    public void revoke(IdentityPrincipal actor,UUID id,String request){
        UUID t=owner(actor,true);var old=key(t,id);
        if(old.revokedAt()!=null)return;
        repo.revokeCurrent(t,id,now());repo.disable(t,id);
        repo.audit(t,actor.userId(),false,"API_KEY_REVOKED","API_KEY",id,request);
    }
    public KeyIssued rotate(IdentityPrincipal actor,UUID id,Instant expires,String request){
        UUID t=owner(actor,true);var old=key(t,id);
        if(old.revokedAt()!=null)throw IdentityFailure.conflict("API_KEY_REVOKED","Integração revogada; não é possível rotacionar.");
        Instant now=now();expires=expiry(expires,now);
        repo.revokeCurrent(t,id,now);var issued=issue(t,id,now,expires);
        repo.audit(t,actor.userId(),false,"API_KEY_ROTATED","API_KEY",id,request);return issued;
    }
}
