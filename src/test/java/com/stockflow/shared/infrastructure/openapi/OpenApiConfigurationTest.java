package com.stockflow.shared.infrastructure.openapi;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Confirma os metadados da documentação sem iniciar o servidor. */
class OpenApiConfigurationTest {

    @Test
    void identifiesCurrentFoundationVersion() {
        // A especificação gerada não deve simular endpoints de negócio futuros.
        var openApi = new OpenApiConfiguration().stockFlowOpenApi("1.0.0");

        assertThat(openApi.getInfo().getTitle()).isEqualTo("StockFlow REST API");
        assertThat(openApi.getInfo().getVersion()).isEqualTo("1.0.0");
        assertThat(openApi.getPaths()).isNull();
        assertThat(openApi.getComponents().getSecuritySchemes()).containsKeys("bearerAuth","apiKey");
    }
}
