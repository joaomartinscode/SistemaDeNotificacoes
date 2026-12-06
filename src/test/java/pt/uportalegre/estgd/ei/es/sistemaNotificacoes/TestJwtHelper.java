package pt.uportalegre.estgd.ei.es.sistemaNotificacoes;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.time.Instant;
import java.util.Date;
import java.util.List;

public final class TestJwtHelper {

    public static final String TEST_ISSUER = "https://mock-idp.local/";
    public static final String TEST_AUDIENCE = "https://sistema-notificacoes-api";
    public static final String APP_NAME_CLAIM = "https://sistema-notificacoes/app_name";

    private TestJwtHelper() {
    }

    public static RSAKey generateRsaKey(String keyId) {
        try {
            return new RSAKeyGenerator(2048)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .keyID(keyId)
                    .generate();
        } catch (JOSEException e) {
            throw new IllegalStateException("Failed to generate test RSA key", e);
        }
    }

    public static String toJwksJson(RSAKey... keys) {
        List<com.nimbusds.jose.jwk.JWK> publicKeys = java.util.Arrays.stream(keys)
                .map(RSAKey::toPublicJWK)
                .map(com.nimbusds.jose.jwk.JWK.class::cast)
                .toList();
        return new JWKSet(publicKeys).toString();
    }

    public static String createSignedToken(
            RSAKey signingKey,
            String issuer,
            String audience,
            String clientId,
            String appName,
            List<String> permissions,
            Instant expiresAt) {
        try {
            Instant now = Instant.now();
            JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                    .issuer(issuer)
                    .audience(audience)
                    .subject(clientId + "@clients")
                    .claim("azp", clientId)
                    .claim("permissions", permissions)
                    .issueTime(Date.from(now.minusSeconds(5)))
                    .expirationTime(Date.from(expiresAt));

            if (appName != null) {
                claims.claim(APP_NAME_CLAIM, appName);
            }

            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .keyID(signingKey.getKeyID())
                    .build();

            SignedJWT signedJWT = new SignedJWT(header, claims.build());
            signedJWT.sign(new RSASSASigner(signingKey));
            return signedJWT.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Failed to sign test JWT", e);
        }
    }
}
