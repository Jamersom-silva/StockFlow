package com.stockflow.identity.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** Segredos opacos de 256 bits. Somente o digest é persistido, nunca o segredo retornado ao cliente. */
public final class OpaqueTokens {
    private static final SecureRandom RANDOM = new SecureRandom();
    private OpaqueTokens() {}
    public static String generate() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    public static String digest(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
    public static String requireDigest(String raw) {
        if (raw == null || !raw.matches("[A-Za-z0-9_-]{43}")) throw IdentityFailure.invalidCredential();
        return digest(raw);
    }
}
