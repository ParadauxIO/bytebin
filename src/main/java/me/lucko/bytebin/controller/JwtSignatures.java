package me.lucko.bytebin.controller;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * JWKS parsing and JWS signature checks for Keycloak access tokens.
 *
 * Supports RSA (RS256/384/512) and P-256 ECDSA (ES256) signing keys. The algorithm
 * must match the key type, so an RSA key can never verify an ES* token or vice versa.
 */
final class JwtSignatures {

    private JwtSignatures() {
    }

    /** Signing keys from a JWKS {@code keys} array, by kid. Unsupported key types are skipped. */
    static Map<String, PublicKey> parseKeys(JsonArray keys) throws GeneralSecurityException {
        Map<String, PublicKey> keyMap = new HashMap<>();
        Base64.Decoder decoder = Base64.getUrlDecoder();
        KeyFactory rsa = KeyFactory.getInstance("RSA");
        KeyFactory ec = KeyFactory.getInstance("EC");

        for (JsonElement elem : keys) {
            JsonObject key = elem.getAsJsonObject();
            String kty = key.has("kty") ? key.get("kty").getAsString() : "";
            String use = key.has("use") ? key.get("use").getAsString() : "sig";
            if (!"sig".equals(use)) continue;
            String kid = key.has("kid") ? key.get("kid").getAsString() : "default";

            if ("RSA".equals(kty)) {
                BigInteger n = new BigInteger(1, decoder.decode(key.get("n").getAsString()));
                BigInteger e = new BigInteger(1, decoder.decode(key.get("e").getAsString()));
                keyMap.put(kid, rsa.generatePublic(new RSAPublicKeySpec(n, e)));
            } else if ("EC".equals(kty) && key.has("crv") && "P-256".equals(key.get("crv").getAsString())) {
                BigInteger x = new BigInteger(1, decoder.decode(key.get("x").getAsString()));
                BigInteger y = new BigInteger(1, decoder.decode(key.get("y").getAsString()));
                keyMap.put(kid, ec.generatePublic(new ECPublicKeySpec(new ECPoint(x, y), p256())));
            }
        }
        return keyMap;
    }

    /**
     * Whether {@code signature} is a valid {@code alg} signature over {@code signingInput}.
     *
     * @throws IllegalArgumentException if the algorithm is unsupported or does not match the key type
     */
    static boolean verify(String alg, PublicKey key, byte[] signingInput, byte[] signature) throws GeneralSecurityException {
        String javaAlg = switch (alg) {
            case "RS256" -> "SHA256withRSA";
            case "RS384" -> "SHA384withRSA";
            case "RS512" -> "SHA512withRSA";
            // JWS carries ECDSA signatures as raw R||S, not DER.
            case "ES256" -> "SHA256withECDSAinP1363Format";
            default -> throw new IllegalArgumentException("Unsupported algorithm: " + alg);
        };
        boolean rsaAlg = alg.startsWith("RS");
        if (rsaAlg ? !(key instanceof RSAPublicKey) : !(key instanceof ECPublicKey)) {
            throw new IllegalArgumentException("Algorithm " + alg + " does not match the signing key type");
        }
        if (!rsaAlg && signature.length != 64) {
            return false;
        }

        Signature sig = Signature.getInstance(javaAlg);
        sig.initVerify(key);
        sig.update(signingInput);
        return sig.verify(signature);
    }

    private static ECParameterSpec p256() throws GeneralSecurityException {
        AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
        params.init(new ECGenParameterSpec("secp256r1"));
        return params.getParameterSpec(ECParameterSpec.class);
    }
}
