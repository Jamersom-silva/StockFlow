package com.stockflow.identity.infrastructure.security;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Set;

/**
 * Chave RSA persistente por instalação (PKCS#8 DER). O operador pode fornecer o arquivo,
 * ou autorizar geração inicial. Jamais substituir automaticamente uma chave existente.
 */
public final class InstallationSigningKey {
    private InstallationSigningKey() {}

    public static KeyPair load(Path path,boolean initialize) {
        try {
            path=path.toAbsolutePath();
            if(!Files.exists(path,LinkOption.NOFOLLOW_LINKS)) {
                if(!initialize) throw new IllegalStateException("Signing key missing; authorize initialization or provision key file.");
                Files.createDirectories(path.getParent());
                var generator=KeyPairGenerator.getInstance("RSA");
                generator.initialize(3072,new SecureRandom());
                byte[] encoded=generator.generateKeyPair().getPrivate().getEncoded();
                // CREATE_NEW impede sobrepor chave de instalação, inclusive em concorrência.
                if(Files.getFileStore(path.getParent()).supportsFileAttributeView("posix")) {
                    try(var channel=Files.newByteChannel(path,Set.of(StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE),
                            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))) {
                        var data=ByteBuffer.wrap(encoded);
                        while(data.hasRemaining()) channel.write(data);
                    }
                } else {
                    Files.write(path,encoded,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
                }
            }
            if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)>16384)
                throw new IllegalStateException("Invalid signing key file.");
            if(Files.getFileStore(path).supportsFileAttributeView("posix")) {
                var permissions=Files.getPosixFilePermissions(path);
                if(permissions.stream().anyMatch(p->p.name().startsWith("GROUP_") || p.name().startsWith("OTHERS_")))
                    throw new IllegalStateException("Signing key file must be private (chmod 600).");
            }
            var factory=KeyFactory.getInstance("RSA");
            var privateKey=(RSAPrivateCrtKey)factory.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(path)));
            if(privateKey.getModulus().bitLength()<2048) throw new IllegalStateException("Signing key RSA modulus too small.");
            var publicKey=factory.generatePublic(new RSAPublicKeySpec(privateKey.getModulus(),privateKey.getPublicExponent()));
            return new KeyPair(publicKey,privateKey);
        } catch (IOException | GeneralSecurityException | ClassCastException ex) {
            // Não incluir conteúdo, bytes ou credenciais no erro.
            throw new IllegalStateException("Unable to initialize installation signing key.",ex);
        }
    }
}
