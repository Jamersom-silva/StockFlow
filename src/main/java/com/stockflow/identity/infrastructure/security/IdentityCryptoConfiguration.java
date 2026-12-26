package com.stockflow.identity.infrastructure.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import java.nio.file.Path;
import java.security.KeyPair;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

/** Primitivas criptográficas da instalação, sem credencial padrão nem segredo versionado. */
@Configuration(proxyBeanMethods=false)
public class IdentityCryptoConfiguration {
    public static final String ISSUER="stockflow";
    public static final String AUDIENCE="stockflow-api";
    public static final Duration ACCESS_TTL=Duration.ofMinutes(15);

    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean PasswordEncoder passwordEncoder() {
        // Argon2id: salt 16 bytes, hash 32 bytes, 19 MiB, 2 iterações, 1 lane (mínimo OWASP).
        // Duas operações simultâneas: preserva memória para fotos, relatórios e banco.
        return new BoundedPasswordEncoder(new Argon2PasswordEncoder(16,32,1,19*1024,2),2);
    }

    @Bean KeyPair stockFlowKeyPair(@Value("${stockflow.security.key-file}") String file,
                                   @Value("${stockflow.security.initialize-key:false}") boolean initialize) {
        return InstallationSigningKey.load(Path.of(file),initialize);
    }

    @Bean JwtEncoder jwtEncoder(KeyPair pair) {
        return NimbusJwtEncoder.withKeyPair((RSAPublicKey)pair.getPublic(),(RSAPrivateKey)pair.getPrivate()).build();
    }

    @Bean JwtDecoder jwtDecoder(KeyPair pair,Clock clock) {
        // Restrição explícita a RS256, emissor, audiência, prazo máximo e claims obrigatórios.
        NimbusJwtDecoder decoder=NimbusJwtDecoder.withPublicKey((RSAPublicKey)pair.getPublic())
                .signatureAlgorithm(SignatureAlgorithm.RS256).build();
        var timestamp=new JwtTimestampValidator(Duration.ZERO);
        timestamp.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamp,
                new JwtIssuerValidator(ISSUER), token->{
            try {
                UUID.fromString(token.getSubject());
                UUID.fromString(token.getClaimAsString("tenant"));
                UUID.fromString(token.getId());
                if(token.getClaim("mv") instanceof Number version && version.longValue()>=0 && token.getAudience()!=null && token.getAudience().contains(AUDIENCE) &&
                        token.getIssuedAt()!=null && token.getExpiresAt()!=null &&
                        !token.getIssuedAt().isAfter(clock.instant().plusSeconds(5)) &&
                        token.getExpiresAt().isAfter(token.getIssuedAt()) &&
                        !token.getExpiresAt().isAfter(token.getIssuedAt().plus(ACCESS_TTL)))
                    return OAuth2TokenValidatorResult.success();
            } catch (RuntimeException ignored) {
                // Claims malformados são tratados genericamente como token inválido.
            }
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
        }));
        return decoder;
    }
}
