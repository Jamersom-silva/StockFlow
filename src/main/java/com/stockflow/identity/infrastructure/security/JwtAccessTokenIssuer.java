package com.stockflow.identity.infrastructure.security;

import com.stockflow.identity.application.AccessTokenIssuer;
import com.stockflow.identity.domain.IdentityPrincipal;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

/** Assina somente subject/tenant e metadados temporais; papel é consultado no banco em cada acesso. */
@Component
public class JwtAccessTokenIssuer implements AccessTokenIssuer {
    private final JwtEncoder encoder;
    private final Clock clock;
    public JwtAccessTokenIssuer(JwtEncoder encoder,Clock clock) { this.encoder=encoder;this.clock=clock; }

    @Override public String issue(IdentityPrincipal principal) {
        var now=clock.instant();
        var claims=JwtClaimsSet.builder()
                .issuer(IdentityCryptoConfiguration.ISSUER)
                .audience(List.of(IdentityCryptoConfiguration.AUDIENCE))
                .subject(principal.userId().toString())
                .claim("tenant",principal.companyId().toString())
                .claim("mv",principal.authVersion())
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(now.plus(IdentityCryptoConfiguration.ACCESS_TTL))
                .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(),claims)).getTokenValue();
    }

    @Override public long expiresInSeconds() { return IdentityCryptoConfiguration.ACCESS_TTL.toSeconds(); }
}
