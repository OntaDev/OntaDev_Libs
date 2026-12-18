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

    private static final String ONTADEV_PUBLIC_KEY = "MIIBojANBgkqhkiG9w0BAQEFAAOCAY8AMIIBigKCAYEApfrzdZbf+EpdaL6x7HaFMyBXsdMF3ykxBYFC24HcVAWO5h0b+SwM"
            + "fNF8Nc3HQm5dJ8g0/aoHLY+bXZ1CHa8XwYx87eOSBXpU/bayYZgHcVq3Auu6qpwO3CLMLq9pnKpKHIpAqAJOwxDD7WnlQOX5"
            + "wby98n7eX4kt5dKpmiZv/GJvlUKC/Fum1r2x/+bBcS+Of5S9La6hKbEbbeEyQVrGIvjeNlOeKKLQYLCmQdhuDWFvGki476XS"
            + "ah6rPp4DpMyfuvqFPdlsYeP4bQCytPB8FqD5orPHg6IxYLS+auKTnPWAB4ok6e5Kl5a6k6KXeK7VjzSzpU1V+S2JbW4lrFTS"
            + "bf9t2S2A6MsWA1/3A7WeitkInTpYTtDAJjTnwxIfHE8sSQ/KkHVSLyU0orz7KsWHfaIEqnepwBSzehXDPSdAHSYTSvNt7nPT"
            + "n7gppy69WfMThZmq1W6wdrfJsVqtieCg60ZEudUBNeyYeMm5iaH5rReO3/3RLVUvh4KKVoZlb+KDAgMBAAE=";

    private InstallerCatalogSignature() {
    }

    static String effectiveKey(String configuredKey, boolean hasPinnedHashes) {
        String key = configuredKey.strip();
        return key.isEmpty() && !hasPinnedHashes ? ONTADEV_PUBLIC_KEY : key;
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
