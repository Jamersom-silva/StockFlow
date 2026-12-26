package com.stockflow.shared.infrastructure.security;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.integration.application.ApiKeyService;
import com.stockflow.identity.application.IdentityService;
import com.stockflow.identity.infrastructure.security.AuthRateLimiter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

import java.util.List;
import java.util.UUID;

/** JWT stateless para identidade. Rotas futuras continuam negadas por padrão. */
@Configuration(proxyBeanMethods=false)
@ConditionalOnWebApplication(type=ConditionalOnWebApplication.Type.SERVLET)
public class SecurityConfiguration {
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,JwtDecoder decoder,IdentityService identities,AuthRateLimiter limiter,ApiKeyService keys,
            @Value("${stockflow.docs.enabled:false}") boolean docsEnabled,
            @Value("${stockflow.ui.enabled:true}") boolean uiEnabled,
            @Value("${stockflow.ui.origin:}") String uiOrigin) throws Exception {

        // API stateless: cookie de refresh restrito à UI e protegido por guarda CSRF própria.
        http.sessionManagement(session->session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .csrf(AbstractHttpConfigurer::disable);

        http.addFilterBefore(new RequestSecurityFilter(limiter,keys,uiEnabled,uiOrigin),BearerTokenAuthenticationFilter.class);
        var entryPoint=(org.springframework.security.web.AuthenticationEntryPoint)(req,res,e)->
                SecurityProblems.write(req,res,401,"INVALID_CREDENTIALS","Credenciais inválidas ou expiradas.");
        http.exceptionHandling(errors->errors.authenticationEntryPoint(entryPoint)
                .accessDeniedHandler((req,res,e)->SecurityProblems.write(req,res,403,"FORBIDDEN","Permissão insuficiente.")));

        // Depois da assinatura/claims, consultar associação vigente; não confiar em papel no token.
        http.oauth2ResourceServer(resource->resource.authenticationEntryPoint(entryPoint)
                .jwt(jwt->jwt.decoder(decoder).jwtAuthenticationConverter(token->{
                    try {
                        var principal=identities.current(UUID.fromString(token.getClaimAsString("tenant")),
                                UUID.fromString(token.getSubject()));
                        var version=token.getClaim("mv");
                        if(!(version instanceof Number number) || number.longValue()!=principal.authVersion())
                            throw IdentityFailure.invalidCredential();
                        return UsernamePasswordAuthenticationToken.authenticated(principal,null,
                                List.of(new SimpleGrantedAuthority("ROLE_"+principal.role().name())));
                    } catch(IdentityFailure | IllegalArgumentException e) {
                        throw new OAuth2AuthenticationException(new OAuth2Error("invalid_token"));
                    }
                })));

        http.authorizeHttpRequests(authorize->{
            authorize.requestMatchers(HttpMethod.GET,"/actuator/health").permitAll();
            if(uiEnabled){
                String[] assets=BrowserUiSecurity.ASSETS.toArray(String[]::new);
                authorize.requestMatchers(HttpMethod.GET,assets).permitAll();
                authorize.requestMatchers(HttpMethod.HEAD,assets).permitAll();
                authorize.requestMatchers(HttpMethod.POST,BrowserUiSecurity.SESSION.toArray(String[]::new)).permitAll();
            }
            if(docsEnabled) authorize.requestMatchers(HttpMethod.GET,"/v3/api-docs","/v3/api-docs/**","/swagger-ui.html","/swagger-ui/**").permitAll();
            authorize.requestMatchers(HttpMethod.POST,"/api/v1/auth/login","/api/v1/auth/refresh","/api/v1/auth/logout","/api/v1/auth/invitations/accept").permitAll();
            authorize.requestMatchers(HttpMethod.GET,"/api/v1/me","/api/v1/company").hasAnyRole("OWNER","MANAGER","OPERATOR","VIEWER");
            authorize.requestMatchers(HttpMethod.PATCH,"/api/v1/company","/api/v1/memberships/*").hasRole("OWNER");
            authorize.requestMatchers(HttpMethod.GET,"/api/v1/memberships").hasRole("OWNER");
            authorize.requestMatchers(HttpMethod.POST,"/api/v1/memberships").hasRole("OWNER");
            authorize.requestMatchers(HttpMethod.GET,"/api/v1/audit-events").hasAnyRole("OWNER","MANAGER");
            // Catálogo: somente rotas implementadas; leituras autenticadas e escritas de gestor.
            authorize.requestMatchers(HttpMethod.GET,"/api/v1/categories","/api/v1/products",
                    "/api/v1/products/*","/api/v1/products/*/variants","/api/v1/variants/*","/api/v1/products/*/image")
                    .hasAnyAuthority("ROLE_OWNER","ROLE_MANAGER","ROLE_OPERATOR","ROLE_VIEWER","SCOPE_catalog:read");
            authorize.requestMatchers(HttpMethod.GET,"/api/v1/suppliers").hasAnyRole("OWNER","MANAGER","OPERATOR","VIEWER");
            authorize.requestMatchers(HttpMethod.POST,"/api/v1/categories","/api/v1/suppliers","/api/v1/products","/api/v1/products/*/variants").hasAnyRole("OWNER","MANAGER");
            authorize.requestMatchers(HttpMethod.PATCH,"/api/v1/categories/*","/api/v1/suppliers/*","/api/v1/products/*","/api/v1/variants/*").hasAnyRole("OWNER","MANAGER");
            authorize.requestMatchers(HttpMethod.PUT,"/api/v1/products/*/image").hasAnyRole("OWNER","MANAGER");
            authorize.requestMatchers(HttpMethod.DELETE,"/api/v1/products/*/image").hasAnyRole("OWNER","MANAGER");
            // Estoque: tipos de movimento têm autorização adicional no caso de uso.
            authorize.requestMatchers(HttpMethod.GET,"/api/v1/locations","/api/v1/inventory","/api/v1/movements","/api/v1/movements/*")
                    .hasAnyAuthority("ROLE_OWNER","ROLE_MANAGER","ROLE_OPERATOR","ROLE_VIEWER","SCOPE_stock:read");
            authorize.requestMatchers(HttpMethod.GET,"/api/v1/batches","/api/v1/batches/*")
                    .hasAnyAuthority("ROLE_OWNER","ROLE_MANAGER","ROLE_OPERATOR","ROLE_VIEWER","SCOPE_batch:read");
            authorize.requestMatchers(HttpMethod.GET,"/api/v1/variants/*/minimum-stock/*").hasAnyRole("OWNER","MANAGER","OPERATOR","VIEWER");
            authorize.requestMatchers(HttpMethod.POST,"/api/v1/movements")
                    .hasAnyAuthority("ROLE_OWNER","ROLE_MANAGER","ROLE_OPERATOR","SCOPE_stock:write");
            authorize.requestMatchers(HttpMethod.POST,"/api/v1/batches").hasAnyRole("OWNER","MANAGER","OPERATOR");
            authorize.requestMatchers(HttpMethod.POST,"/api/v1/locations","/api/v1/movements/*/reversals").hasAnyRole("OWNER","MANAGER");
            authorize.requestMatchers(HttpMethod.PATCH,"/api/v1/locations/*").hasAnyRole("OWNER","MANAGER");
            authorize.requestMatchers(HttpMethod.PUT,"/api/v1/variants/*/minimum-stock/*").hasAnyRole("OWNER","MANAGER");
            // Validades: VIEWER apenas lê; operadores registram observação e reconhecem, gestores configuram.
            authorize.requestMatchers(HttpMethod.GET,"/api/v1/products/*/expiration-policy","/api/v1/inspections","/api/v1/inspections/*").hasAnyRole("OWNER","MANAGER","OPERATOR","VIEWER");
            authorize.requestMatchers(HttpMethod.PUT,"/api/v1/products/*/expiration-policy").hasAnyRole("OWNER","MANAGER");
            authorize.requestMatchers(HttpMethod.POST,"/api/v1/inspections","/api/v1/alerts/*/acknowledgement").hasAnyRole("OWNER","MANAGER","OPERATOR");
            authorize.requestMatchers(HttpMethod.GET,"/api/v1/alerts")
                    .hasAnyAuthority("ROLE_OWNER","ROLE_MANAGER","ROLE_OPERATOR","ROLE_VIEWER","SCOPE_alerts:read");
            // Administração de chaves é exclusivamente humana. PDV acessa somente os próprios eventos.
            authorize.requestMatchers(HttpMethod.GET,"/api/v1/api-keys","/api/v1/api-keys/*").hasRole("OWNER");
            authorize.requestMatchers(HttpMethod.POST,"/api/v1/api-keys","/api/v1/api-keys/*/rotation").hasRole("OWNER");
            authorize.requestMatchers(HttpMethod.DELETE,"/api/v1/api-keys/*").hasRole("OWNER");
            authorize.requestMatchers(HttpMethod.POST,"/api/v1/integrations/sales").hasAuthority("SCOPE_sales:write");
            authorize.requestMatchers(HttpMethod.GET,"/api/v1/integrations/sales").hasAnyAuthority("ROLE_OWNER","SCOPE_sales:write");
            // Relatórios carregam dados de toda a empresa: operadores não exportam.
            authorize.requestMatchers(HttpMethod.GET,"/api/v1/reports/expirations","/api/v1/reports/inventory","/api/v1/reports/movements",
                    "/api/v1/reports/losses","/api/v1/reports/inspections").hasAnyRole("OWNER","MANAGER","VIEWER");
            authorize.anyRequest().denyAll();
        });
        return http.build();
    }
}
