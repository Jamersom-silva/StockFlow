package com.stockflow.integration.application;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.application.IdentityService;
import com.stockflow.integration.domain.IntegrationData.*;
import com.stockflow.inventory.application.InventoryRepository;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** A autorização revalida estado e escopo no banco mesmo após autenticação HTTP. */
class ApiKeyServiceTest {
    @Test void rejectsExpiredRevokedOrCrossIntegrationCredentialAndMissingScope() throws Exception {
        var repo=mock(IntegrationRepository.class);var inventory=mock(InventoryRepository.class);
        var generator=java.security.KeyPairGenerator.getInstance("RSA");generator.initialize(2048);
        var crypto=new ApiKeyCrypto(generator.generateKeyPair());var identities=mock(IdentityService.class);
        Instant now=Instant.parse("2026-12-26T12:00:00Z");
        var service=new ApiKeyService(repo,inventory,identities,crypto,Clock.fixed(now,ZoneOffset.UTC));
        var p=new Principal(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),Set.of("catalog:read"));
        when(inventory.lockTenant(p.companyId(),false)).thenReturn(Optional.of("America/Recife"));
        String raw=crypto.generate(p.credentialId()),hash=crypto.digest(raw);
        when(repo.credential(p.credentialId())).thenReturn(Optional.of(new Credential(p,hash,now,null,true)));
        assertThatThrownBy(()->service.authenticate(raw,"peer")).isInstanceOf(IdentityFailure.class).extracting(e->((IdentityFailure)e).status()).isEqualTo(401);
        when(repo.credential(p.credentialId())).thenReturn(Optional.of(new Credential(p,hash,now.plusSeconds(60),now,true)));
        assertThatThrownBy(()->service.require(p,"catalog:read",false)).isInstanceOf(IdentityFailure.class).extracting(e->((IdentityFailure)e).status()).isEqualTo(401);
        when(repo.credential(p.credentialId())).thenReturn(Optional.of(new Credential(p,hash,now.plusSeconds(60),null,true)));
        assertThat(service.authenticate(raw,"peer")).isEqualTo(p);
        assertThat(service.require(p,"catalog:read",false)).isEqualTo(ZoneId.of("America/Recife"));
        assertThatThrownBy(()->service.require(p,"sales:write",false)).isInstanceOf(IdentityFailure.class).extracting(e->((IdentityFailure)e).status()).isEqualTo(403);
        var fake=new Principal(p.companyId(),UUID.randomUUID(),p.credentialId(),p.scopes());
        assertThatThrownBy(()->service.require(fake,"catalog:read",false)).isInstanceOf(IdentityFailure.class).extracting(e->((IdentityFailure)e).status()).isEqualTo(401);
    }
}
