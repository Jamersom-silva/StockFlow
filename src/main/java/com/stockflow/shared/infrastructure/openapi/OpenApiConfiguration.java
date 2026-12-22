package com.stockflow.shared.infrastructure.openapi;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Define os metadados da documentação gerada a partir dos controllers existentes.
 * A especificação de planejamento (58 operações) continua em docs/openapi.json.
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfiguration {

    @Bean
    OpenAPI stockFlowOpenApi(@Value("${stockflow.version:0.1.0-SNAPSHOT}") String version) {
        // Não anunciamos endpoints ou mecanismos de autenticação ainda não implementados.
        return new OpenAPI().info(new Info()
                .title("StockFlow REST API")
                .version(version)
                .description("Self-hosted inventory and expiration management API. Foundation stage."));
    }
}
