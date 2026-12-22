package com.stockflow.shared.infrastructure.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Segurança inicial fail-closed: somente saúde e documentação local opt-in.
 * Não implementa JWT, RBAC ou API Keys; nenhuma rota de negócio está liberada.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            @Value("${stockflow.docs.enabled:false}") boolean docsEnabled) throws Exception {

        // API sem sessão. Não oferecemos formulário, login básico nem credenciais padrão.
        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable);

        // CSRF permanece habilitado até definirmos autenticação e fluxo de cookies.
        // A documentação usa apenas GET/HEAD; não autoriza operações de escrita.
        http.authorizeHttpRequests(authorize -> {
            authorize.requestMatchers(HttpMethod.GET, "/actuator/health").permitAll();
            if (docsEnabled) {
                authorize.requestMatchers(HttpMethod.GET,
                        "/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**")
                        .permitAll();
            }

            // Qualquer endpoint novo deve ter autorização explícita antes de ser utilizado.
            authorize.anyRequest().denyAll();
        });

        return http.build();
    }
}
