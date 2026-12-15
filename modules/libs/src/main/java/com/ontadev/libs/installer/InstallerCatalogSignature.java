package com.ontadev.libs.installer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;

final class InstallerCatalogSignature {
    static final String SIGNATURE_HEADER = "X-OntaDev-Catalog-Signature";
    static final String EXPIRY_HEADER = "X-OntaDev-Catalog-Expires";

    private InstallerCatalogSignature() {
    }

    static long verify(byte[] bytes, String publicKey, String expiresHeader, String signatureHeader) throws IOException {
        return verify(bytes, publicKey, expiresHeader, signatureHeader, Instant.now().getEpochSecond());
    }

    static long verify(byte[] bytes, String publicKey, String expiresHeader, String signatureHeader, long now)
            throws IOException {
        if (publicKey.length() > 4096 || expiresHeader == null || !expiresHeader.matches("[0-9]{1,12}")
                || signatureHeader == null || signatureHeader.length() > 2048) {
            throw new IOException("Нет подписи доверенного каталога");
        }
        long expires = Long.parseLong(expiresHeader);
        if (expires <= now || expires > now + 135) {
            throw new IOException("Подпись каталога просрочена или время сервера отличается");
        }
        try {
            var decoded = Base64.getDecoder().decode(publicKey);
            var key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(decoded));
            if (!(key instanceof RSAPublicKey) || ((RSAPublicKey) key).getModulus().bitLength() < 3072) {
                throw new GeneralSecurityException("Unsupported catalog key");
            }
            var signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(key);
            signature.update(("OntaDev-Libs-Catalog-v1\n" + expires + "\n").getBytes(StandardCharsets.US_ASCII));
            signature.update(bytes);
            if (!signature.verify(Base64.getDecoder().decode(signatureHeader))) {
                throw new GeneralSecurityException("Invalid catalog signature");
            }
            return expires;
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IOException("Подпись каталога не прошла проверку", e);
        }
    }
}
