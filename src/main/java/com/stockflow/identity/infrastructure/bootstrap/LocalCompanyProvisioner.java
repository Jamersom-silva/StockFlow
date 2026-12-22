package com.stockflow.identity.infrastructure.bootstrap;

import com.stockflow.identity.application.IdentityService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

/**
 * Provisionamento exclusivamente local. Executar comando one-shot com web-application-type=none.
 * O operador escolhe UUID da empresa e fornece a senha via ambiente, nunca argumento de linha.
 */
@Component
@ConditionalOnProperty(name="stockflow.bootstrap.enabled",havingValue="true")
public class LocalCompanyProvisioner implements ApplicationRunner {
    private final IdentityService identity;
    private final Environment environment;
    private final ApplicationContext context;

    public LocalCompanyProvisioner(IdentityService identity,Environment environment,ApplicationContext context) {
        this.identity=identity;this.environment=environment;this.context=context;
    }
    @Override public void run(ApplicationArguments args) {
        if(context instanceof WebApplicationContext || !"none".equalsIgnoreCase(environment.getProperty("spring.main.web-application-type")))
            throw new IllegalStateException("Company provisioning requires non-web mode.");
        String email=environment.getRequiredProperty("STOCKFLOW_BOOTSTRAP_OWNER_EMAIL");
        String password=environment.getRequiredProperty("STOCKFLOW_BOOTSTRAP_OWNER_PASSWORD");
        if(email.length()>254 || !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+") || password.isBlank() || password.length()>1024)
            throw new IllegalStateException("Invalid bootstrap credentials.");
        var company=identity.provision(UUID.fromString(environment.getRequiredProperty("STOCKFLOW_BOOTSTRAP_COMPANY_ID")),
                environment.getRequiredProperty("STOCKFLOW_BOOTSTRAP_COMPANY_NAME"),
                environment.getProperty("STOCKFLOW_BOOTSTRAP_TIME_ZONE","America/Recife"),email,password,UUID.randomUUID().toString());
        // Somente identificador necessário ao login; nenhuma senha ou token.
        System.out.println("StockFlow company provisioned: "+company.id());
    }
}
