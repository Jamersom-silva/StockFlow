package com.stockflow.shared.infrastructure.security;

import org.junit.jupiter.api.Test;
import com.stockflow.identity.application.IdentityService;
import com.stockflow.integration.application.ApiKeyService;
import com.stockflow.integration.domain.IntegrationData.Principal;
import java.util.Set;
import com.stockflow.identity.infrastructure.security.AuthRateLimiter;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.identity.domain.Role;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.mockito.BDDMockito.given;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Teste isolado das regras HTTP, sem depender do PostgreSQL ou do Docker.
 */
@WebMvcTest(controllers = SecurityConfigurationTest.ProbeController.class,
        properties = "stockflow.docs.enabled=false",
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import({SecurityConfiguration.class, SecurityConfigurationTest.ProbeController.class})
class SecurityConfigurationTest {

    @Autowired
    private MockMvc mvc;
    @MockitoBean private JwtDecoder decoder;
    @MockitoBean private IdentityService identities;
    @MockitoBean private AuthRateLimiter limiter;
    @MockitoBean private ApiKeyService keys;

    @Test
    void allowsOnlyHealthProbe() throws Exception {
        // A rota de saúde deve estar disponível para monitoramento local.
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void deniesFutureBusinessRoutesAndDocsByDefault() throws Exception {
        // Mesmo existindo um controller, uma rota sem regra explícita é inacessível.
        mvc.perform(get("/api/v1/products")).andExpect(status().isUnauthorized());
        mvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
    }

    @Test
    void authenticatesOnlyCurrentMembershipAndChecksRole() throws Exception {
        var user = UUID.randomUUID();
        var tenant = UUID.randomUUID();
        var jwt = Jwt.withTokenValue("sample-token").header("alg", "RS256")
                .subject(user.toString()).claim("tenant", tenant.toString()).claim("mv", 0).build();
        given(decoder.decode("sample-token")).willReturn(jwt);
        given(identities.current(tenant, user)).willReturn(new IdentityPrincipal(user, tenant, Role.OPERATOR, "worker@example.com", 0));
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer sample-token")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/memberships").header("Authorization", "Bearer sample-token")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/products").header("Authorization", "Bearer sample-token")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/inventory").header("Authorization", "Bearer sample-token")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/alerts").header("Authorization", "Bearer sample-token")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/reports/inventory").header("Authorization", "Bearer sample-token")).andExpect(status().isForbidden());
        given(identities.current(tenant,user)).willReturn(new IdentityPrincipal(user,tenant,Role.VIEWER,"viewer@example.com",0));
        mvc.perform(get("/api/v1/reports/inventory").header("Authorization", "Bearer sample-token")).andExpect(status().isOk());
        given(identities.current(tenant,user)).willReturn(new IdentityPrincipal(user,tenant,Role.OPERATOR,"worker@example.com",0));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/products")
                .header("Authorization", "Bearer sample-token").contentType("application/json").content("{}")).andExpect(status().isForbidden());
        given(identities.current(tenant, user)).willReturn(new IdentityPrincipal(user, tenant, Role.OPERATOR, "worker@example.com", 1));
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer sample-token")).andExpect(status().isUnauthorized());
    }

    @Test
    void permitsOnlyExplicitIntegrationScopesAndRejectsMixedCredentials() throws Exception {
        var principal=new Principal(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),Set.of("catalog:read"));
        given(keys.authenticate(org.mockito.ArgumentMatchers.eq("sample-key"),org.mockito.ArgumentMatchers.anyString())).willReturn(principal);
        mvc.perform(get("/api/v1/products").header("X-API-Key","sample-key")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/inventory").header("X-API-Key","sample-key")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/me").header("X-API-Key","sample-key")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/reports/inventory").header("X-API-Key","sample-key")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/products").header("X-API-Key","sample-key").header("Authorization","Bearer sample-token")).andExpect(status().isUnauthorized());
    }

    @RestController
    static class ProbeController {
        // Controller exclusivo do teste: não representa endpoints reais de negócio.
        @GetMapping({"/actuator/health", "/api/v1/products", "/api/v1/inventory", "/api/v1/alerts", "/api/v1/reports/inventory", "/v3/api-docs", "/actuator/env", "/api/v1/me", "/api/v1/memberships"})
        String probe() {
            return "probe";
        }
    }
}
