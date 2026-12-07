package pt.uportalegre.estgd.ei.es.clientapp.client;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

@Component
public class OAuth2TokenClient {

    private static final Logger log = LoggerFactory.getLogger(OAuth2TokenClient.class);

    @Value("${auth0.domain:}")
    private String auth0Domain;

    @Value("${auth0.token-uri:}")
    private String configuredTokenUri;

    @Value("${auth0.audience:https://sistema-notificacoes-api}")
    private String audience;

    @Value("${auth0.client-id:}")
    private String clientId;

    @Value("${auth0.client-secret:}")
    private String clientSecret;

    @Value("${auth0.token-refresh-skew-seconds:30}")
    private long refreshSkewSeconds;

    private final RestClient restClient;
    private final Clock clock;
    private CachedToken cachedToken;

    public OAuth2TokenClient() {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(5));
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
        this.clock = Clock.systemUTC();
    }

    public OAuth2TokenClient(
            RestClient restClient,
            String tokenUri,
            String audience,
            String clientId,
            String clientSecret,
            long refreshSkewSeconds,
            Clock clock) {
        this.restClient = restClient;
        this.configuredTokenUri = tokenUri;
        this.audience = audience;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.refreshSkewSeconds = refreshSkewSeconds;
        if (clock != null) {
            this.clock = clock;
        } else {
            this.clock = Clock.systemUTC();
        }
    }

    public synchronized String getAccessToken() {
        if (isValid(this.cachedToken)) {
            return this.cachedToken.accessToken();
        }
        this.cachedToken = fetchNewToken();
        return this.cachedToken.accessToken();
    }

    public synchronized void invalidateToken() {
        this.cachedToken = null;
    }

    private boolean isValid(CachedToken token) {
        if (token == null || !hasText(token.accessToken())) {
            return false;
        }
        long skew = Math.max(0, refreshSkewSeconds);
        Instant refreshThreshold = token.expiresAt().minusSeconds(skew);
        return clock.instant().isBefore(refreshThreshold);
    }

    private CachedToken fetchNewToken() {
        if (!hasText(clientId) || !hasText(clientSecret)) {
            throw new IllegalStateException("Auth0 client credentials (auth0.client-id / auth0.client-secret) are not configured.");
        }

        String tokenUri = resolveTokenUri();
        Map<String, String> payload = Map.of(
                "grant_type", "client_credentials",
                "client_id", clientId,
                "client_secret", clientSecret,
                "audience", audience
        );

        try {
            TokenResponse response = restClient.post()
                    .uri(tokenUri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(TokenResponse.class);

            if (response == null || !hasText(response.accessToken())) {
                throw new IllegalStateException("Identity provider returned an empty access token.");
            }

            long expiresIn = 300L;
            if (response.expiresIn() != null && response.expiresIn() > 0) {
                expiresIn = response.expiresIn();
            }
            log.info("Acquired OAuth2 access token from {} (expiresIn={}s)", tokenUri, expiresIn);
            return new CachedToken(response.accessToken(), clock.instant().plusSeconds(expiresIn));
        } catch (RestClientException e) {
            log.error("Failed to obtain OAuth2 access token from {}: {}", tokenUri, e.getMessage());
            throw new IllegalStateException("Could not authenticate with Auth0: " + e.getMessage(), e);
        }
    }

    private String resolveTokenUri() {
        if (hasText(configuredTokenUri)) {
            return configuredTokenUri.trim();
        }
        if (!hasText(auth0Domain)) {
            throw new IllegalStateException("Property 'auth0.domain' is not configured.");
        }

        String normalized = auth0Domain.trim();
        if (normalized.startsWith("https://")) {
            normalized = normalized.substring("https://".length());
        } else if (normalized.startsWith("http://")) {
            normalized = normalized.substring("http://".length());
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return "https://" + normalized + "/oauth/token";
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private record CachedToken(String accessToken, Instant expiresAt) {
    }

    public record TokenResponse(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("token_type") String tokenType,
            @JsonProperty("expires_in") Long expiresIn
    ) {
    }
}
