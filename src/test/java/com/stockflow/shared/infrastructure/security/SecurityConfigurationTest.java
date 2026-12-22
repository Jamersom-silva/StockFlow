package com.stockflow.shared.infrastructure.security;

import org.junit.jupiter.api.Test;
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

    @Test
    void allowsOnlyHealthProbe() throws Exception {
        // A rota de saúde deve estar disponível para monitoramento local.
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void deniesFutureBusinessRoutesAndDocsByDefault() throws Exception {
        // Mesmo existindo um controller, uma rota sem regra explícita é inacessível.
        mvc.perform(get("/api/v1/products")).andExpect(status().isForbidden());
        mvc.perform(get("/v3/api-docs")).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/env")).andExpect(status().isForbidden());
    }

    @RestController
    static class ProbeController {
        // Controller exclusivo do teste: não representa endpoints reais de negócio.
        @GetMapping({"/actuator/health", "/api/v1/products", "/v3/api-docs", "/actuator/env"})
        String probe() {
            return "probe";
        }
    }
}
