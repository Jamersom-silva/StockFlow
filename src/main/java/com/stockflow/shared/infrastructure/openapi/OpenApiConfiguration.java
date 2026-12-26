package com.stockflow.shared.infrastructure.openapi;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Define os metadados da documentação gerada a partir dos controllers existentes.
 * A especificação de referência continua em docs/openapi.json.
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfiguration {

    @Bean
    OpenAPI stockFlowOpenApi(@Value("${stockflow.version:0.1.0-SNAPSHOT}") String version) {
        // Documenta JWT para pessoas e API key para sistemas externos.
        return new OpenAPI().info(new Info()
                .title("StockFlow REST API")
                .version(version)
                .description("Self-hosted inventory and expiration management API. JWT and scoped API key integrations."))
                .components(new Components().addSecuritySchemes("bearerAuth",new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT"))
                        .addSecuritySchemes("apiKey",new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER).name("X-API-Key")));
    }
}
