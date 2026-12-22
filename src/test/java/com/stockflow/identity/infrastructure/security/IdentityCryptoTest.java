package com.stockflow.identity.infrastructure.security;

import com.stockflow.identity.application.IdentityFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class IdentityCryptoTest {
    @TempDir Path directory;

    @Test
    void persistsInstallationKeyAndRejectsInvalidJwtClaims() {
        // Chave não é regenerada a cada reinício; instalações diferentes não confiam entre si.
        var key = InstallationSigningKey.load(directory.resolve("private.pk8"), true);
        var loaded = InstallationSigningKey.load(directory.resolve("private.pk8"), false);
        assertThat(loaded.getPublic().getEncoded()).isEqualTo(key.getPublic().getEncoded());
        var other = InstallationSigningKey.load(directory.resolve("other.pk8"), true);
        var cfg = new IdentityCryptoConfiguration();
        var now = Instant.now();
        var clock = Clock.fixed(now, ZoneOffset.UTC);
        var decoder = cfg.jwtDecoder(key, clock);
        var encoder = cfg.jwtEncoder(key);
        var valid = claims(now, now.plusSeconds(900), "stockflow", "stockflow-api");
        var token = encoder.encode(JwtEncoderParameters.from(valid)).getTokenValue();
        assertThat(decoder.decode(token).getSubject()).isEqualTo(valid.getSubject());
        assertThatThrownBy(() -> cfg.jwtDecoder(other, clock).decode(token)).isInstanceOf(JwtException.class);
        for (var invalid : List.of(
                claims(now.minusSeconds(901),now.minusSeconds(1),"stockflow","stockflow-api"),
                claims(now,now.plusSeconds(901),"stockflow","stockflow-api"),
                claims(now,now.plusSeconds(900),"other","stockflow-api"),
                claims(now,now.plusSeconds(900),"stockflow","other"))) {
            var raw = encoder.encode(JwtEncoderParameters.from(invalid)).getTokenValue();
            assertThatThrownBy(() -> decoder.decode(raw)).isInstanceOf(JwtException.class);
        }
    }

    private JwtClaimsSet claims(Instant issued,Instant expiry,String issuer,String audience) {
        return JwtClaimsSet.builder().subject(UUID.randomUUID().toString()).id(UUID.randomUUID().toString())
                .issuer(issuer).audience(List.of(audience)).issuedAt(issued).expiresAt(expiry)
                .claim("tenant",UUID.randomUUID().toString()).claim("mv",0).build();
    }

    @Test
    void validatesPasswordsAndLimitsAuthenticationAttempts() {
        // Senhas iguais recebem salts diferentes e tentativas excedentes são limitadas.
        var passwords = new IdentityCryptoConfiguration().passwordEncoder();
        String hash = passwords.encode("a-long-test-password");
        assertThat(hash).startsWith("$argon2id$").isNotEqualTo(passwords.encode("a-long-test-password"));
        assertThat(passwords.matches("a-long-test-password",hash)).isTrue();
        assertThat(passwords.matches("incorrect",hash)).isFalse();
        var limiter = new AuthRateLimiter(Clock.systemUTC());
        limiter.check("account:test",2);
        limiter.check("account:test",2);
        assertThatThrownBy(() -> limiter.check("account:test",2)).isInstanceOf(IdentityFailure.class);
        limiter.check("account:other",2);
    }
}
