package com.stockflow.integration.application;

import com.stockflow.identity.application.IdentityFailure;
import org.junit.jupiter.api.Test;
import java.security.KeyPairGenerator;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

/** Verifica formato, aleatoriedade, derivação por instalação e comparação de digest. */
class ApiKeyCryptoTest {
    @Test void credentialsAreInstallationSpecificAndRawSecretIsNeverTheDigest() throws Exception {
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(2048);
        var pair=generator.generateKeyPair();var crypto=new ApiKeyCrypto(pair);
        var id=UUID.randomUUID();String raw=crypto.generate(id),digest=crypto.digest(raw);
        assertThat(crypto.publicId(raw)).isEqualTo(id);
        assertThat(digest).matches("[0-9a-f]{64}").isNotEqualTo(raw);
        assertThat(crypto.matches(raw,digest)).isTrue();
        assertThat(new ApiKeyCrypto(pair).matches(raw,digest)).isTrue();
        assertThat(new ApiKeyCrypto(generator.generateKeyPair()).matches(raw,digest)).isFalse();
        String other=crypto.generate(id);
        assertThat(other).isNotEqualTo(raw);
        assertThat(crypto.matches(other,digest)).isFalse();
        assertThatThrownBy(()->crypto.publicId("sfk_invalida")).isInstanceOf(IdentityFailure.class);
    }
}
