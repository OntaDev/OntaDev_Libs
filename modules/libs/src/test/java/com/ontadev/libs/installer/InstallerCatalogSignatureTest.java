package com.ontadev.libs.installer;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class InstallerCatalogSignatureTest {
    @Test
    void defaultsToBundledRsaKeyOnlyWithoutManualPins() throws Exception {
        String bundled = InstallerCatalogSignature.effectiveKey("", false);
        var key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(bundled)));
        assertEquals(3072, ((RSAPublicKey) key).getModulus().bitLength());
        assertEquals("", InstallerCatalogSignature.effectiveKey(" ", true));
        assertEquals("custom", InstallerCatalogSignature.effectiveKey(" custom ", false));
        assertEquals("custom", InstallerCatalogSignature.effectiveKey(" custom ", true));
    }

    @Test
    void checksRawBodyKeyAndExpiryWithoutFallingBackToUnsignedContent() throws Exception {
        KeyPairGenerator keys = KeyPairGenerator.getInstance("RSA");
        keys.initialize(3072);
        KeyPair trusted = keys.generateKeyPair();
        KeyPair other = keys.generateKeyPair();
        String pub = Base64.getEncoder().encodeToString(trusted.getPublic().getEncoded());
        byte[] body = "[]".getBytes(StandardCharsets.UTF_8);
        long now = 1760000000L;
        long expires = now + 120;
        String valid = sign(body, expires, trusted);

        assertEquals(expires, InstallerCatalogSignature.verify(body, pub, Long.toString(expires), valid, now));
        assertThrows(IOException.class, () -> InstallerCatalogSignature.verify(
                "[{}]".getBytes(StandardCharsets.UTF_8), pub, Long.toString(expires), valid, now));
        assertThrows(IOException.class, () -> InstallerCatalogSignature.verify(
                body, pub, Long.toString(expires), sign(body, expires, other), now));
        assertThrows(IOException.class, () -> InstallerCatalogSignature.verify(
                body, pub, Long.toString(expires - 1), valid, now));
        assertThrows(IOException.class, () -> InstallerCatalogSignature.verify(
                body, pub, Long.toString(expires), valid, expires));
        assertThrows(IOException.class, () -> InstallerCatalogSignature.verify(
                body, pub, Long.toString(expires + 120), sign(body, expires + 120, trusted), now));
        assertThrows(IOException.class, () -> InstallerCatalogSignature.verify(body, pub, null, null, now));
    }

    private static String sign(byte[] body, long expires, KeyPair key) throws Exception {
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(key.getPrivate());
        signature.update(("OntaDev-Libs-Catalog-v1\n" + expires + "\n").getBytes(StandardCharsets.US_ASCII));
        signature.update(body);
        return Base64.getEncoder().encodeToString(signature.sign());
    }
}
