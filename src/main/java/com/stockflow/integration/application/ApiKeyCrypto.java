package com.stockflow.integration.application;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.application.OpaqueTokens;
import org.springframework.stereotype.Component;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.UUID;

/** Deriva uma chave HMAC de domínio separado da chave persistente da instalação. */
@Component
public final class ApiKeyCrypto {
    private final byte[] pepper;
    public ApiKeyCrypto(KeyPair pair) {
        pepper=hmac(pair.getPrivate().getEncoded(),"StockFlow/API-Key/HMAC/v1");
    }
    private static byte[] hmac(byte[] key,String raw) {
        try {
            var mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key,"HmacSHA256"));
            return mac.doFinal(raw.getBytes(StandardCharsets.UTF_8));
        } catch(GeneralSecurityException ex){throw new IllegalStateException("HMAC indisponível",ex);}
    }
    public String generate(UUID credentialId){return "sfk_"+credentialId+"."+OpaqueTokens.generate();}
    public String digest(String raw){return HexFormat.of().formatHex(hmac(pepper,raw));}
    public UUID publicId(String raw) {
        if(raw==null || !raw.matches("sfk_[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.[A-Za-z0-9_-]{43}"))
            throw IdentityFailure.invalidCredential();
        return UUID.fromString(raw.substring(4,40));
    }
    public boolean matches(String raw,String stored) {
        return MessageDigest.isEqual(hmac(pepper,raw),HexFormat.of().parseHex(stored));
    }
}
