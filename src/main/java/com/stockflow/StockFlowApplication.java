package com.stockflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * Ponto de entrada do monólito modular StockFlow.
 * Os módulos abaixo do pacote com.stockflow serão encontrados pelo Spring.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class StockFlowApplication {

    public static void main(String[] args) {
        // Desabilitamos o usuário padrão gerado pelo Spring: identidade será implementada na etapa 05.
        SpringApplication.run(StockFlowApplication.class, args);
    }
}
