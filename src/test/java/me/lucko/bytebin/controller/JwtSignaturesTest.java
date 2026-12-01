package me.lucko.bytebin.controller;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JwtSignaturesTest {

    private static final byte[] INPUT = "header.payload".getBytes(StandardCharsets.UTF_8);

    private static KeyPair rsa() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        return gen.generateKeyPair();
    }

    private static KeyPair ec() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"));
        return gen.generateKeyPair();
    }

    private static byte[] sign(String javaAlg, KeyPair pair) throws Exception {
        Signature sig = Signature.getInstance(javaAlg);
        sig.initSign(pair.getPrivate());
        sig.update(INPUT);
        return sig.sign();
    }

    private static String b64(BigInteger v, int len) {
        byte[] raw = v.toByteArray();
        byte[] out = new byte[len];
        int copy = Math.min(raw.length, len);
        System.arraycopy(raw, raw.length - copy, out, len - copy, copy);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(out);
    }

    private static JsonObject jwk(String kid, PublicKey key) {
        JsonObject o = new JsonObject();
        o.addProperty("kid", kid);
        o.addProperty("use", "sig");
        if (key instanceof RSAPublicKey r) {
            o.addProperty("kty", "RSA");
            o.addProperty("n", Base64.getUrlEncoder().withoutPadding().encodeToString(r.getModulus().toByteArray()));
            o.addProperty("e", Base64.getUrlEncoder().withoutPadding().encodeToString(r.getPublicExponent().toByteArray()));
        } else {
            ECPublicKey e = (ECPublicKey) key;
            o.addProperty("kty", "EC");
            o.addProperty("crv", "P-256");
            o.addProperty("x", b64(e.getW().getAffineX(), 32));
            o.addProperty("y", b64(e.getW().getAffineY(), 32));
        }
        return o;
    }

    @Test
    void parsesRsaAndP256KeysAndSkipsEncryptionKeys() throws Exception {
        JsonArray keys = new JsonArray();
        keys.add(jwk("rsa", rsa().getPublic()));
        keys.add(jwk("ec", ec().getPublic()));
        JsonObject enc = jwk("enc", rsa().getPublic());
        enc.addProperty("use", "enc");
        keys.add(enc);

        Map<String, PublicKey> parsed = JwtSignatures.parseKeys(keys);
        assertEquals(2, parsed.size());
        assertInstanceOf(RSAPublicKey.class, parsed.get("rsa"));
        assertInstanceOf(ECPublicKey.class, parsed.get("ec"));
    }

    @Test
    void verifiesRs256AndEs256FromParsedKeys() throws Exception {
        KeyPair r = rsa();
        KeyPair e = ec();
        JsonArray keys = new JsonArray();
        keys.add(jwk("rsa", r.getPublic()));
        keys.add(jwk("ec", e.getPublic()));
        Map<String, PublicKey> parsed = JwtSignatures.parseKeys(keys);

        assertTrue(JwtSignatures.verify("RS256", parsed.get("rsa"), INPUT, sign("SHA256withRSA", r)));
        assertTrue(JwtSignatures.verify("ES256", parsed.get("ec"), INPUT, sign("SHA256withECDSAinP1363Format", e)));
    }

    @Test
    void rejectsForgedAndTamperedSignatures() throws Exception {
        KeyPair e = ec();
        byte[] forged = sign("SHA256withECDSAinP1363Format", ec());
        assertFalse(JwtSignatures.verify("ES256", e.getPublic(), INPUT, forged));

        byte[] good = sign("SHA256withECDSAinP1363Format", e);
        byte[] tampered = Arrays.copyOf(good, good.length);
        tampered[10] ^= 1;
        assertFalse(JwtSignatures.verify("ES256", e.getPublic(), INPUT, tampered));
        assertFalse(JwtSignatures.verify("ES256", e.getPublic(), INPUT, sign("SHA256withECDSA", e)), "DER encoding is not JWS");
    }

    @Test
    void rejectsAlgorithmKeyTypeMismatchAndUnsupportedAlgorithms() throws Exception {
        KeyPair r = rsa();
        KeyPair e = ec();
        assertThrows(IllegalArgumentException.class, () -> JwtSignatures.verify("ES256", r.getPublic(), INPUT, new byte[64]));
        assertThrows(IllegalArgumentException.class, () -> JwtSignatures.verify("RS256", e.getPublic(), INPUT, new byte[256]));
        assertThrows(IllegalArgumentException.class, () -> JwtSignatures.verify("HS256", r.getPublic(), INPUT, new byte[32]));
        assertThrows(IllegalArgumentException.class, () -> JwtSignatures.verify("none", r.getPublic(), INPUT, new byte[0]));
    }
}
