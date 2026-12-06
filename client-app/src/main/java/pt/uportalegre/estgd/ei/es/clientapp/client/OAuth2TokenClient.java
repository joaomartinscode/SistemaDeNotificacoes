package pt.uportalegre.estgd.ei.es.clientapp.client;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
    private long refreshSkewSeconds = 30;

    private RestClient restClient;
    private Clock clock = Clock.systemUTC();
    private volatile CachedToken cachedToken;

    @Autowired
    public OAuth2TokenClient() {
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
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @PostConstruct
    public void init() {
        if (this.restClient == null) {
            SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
            requestFactory.setConnectTimeout(Duration.ofSeconds(5));
            requestFactory.setReadTimeout(Duration.ofSeconds(5));
            this.restClient = RestClient.builder().requestFactory(requestFactory).build();
        }
    }

    public String getAccessToken() {
        CachedToken current = this.cachedToken;
        if (isValid(current)) {
            return current.accessToken();
        }
        synchronized (this) {
            if (isValid(this.cachedToken)) {
                return this.cachedToken.accessToken();
            }
            this.cachedToken = fetchNewToken();
            return this.cachedToken.accessToken();
        }
    }

    public synchronized void invalidateToken() {
        this.cachedToken = null;
    }

    private boolean isValid(CachedToken token) {
        return token != null
                && token.accessToken() != null
                && !token.accessToken().isBlank()
                && clock.instant().isBefore(token.expiresAt().minusSeconds(Math.max(0, refreshSkewSeconds)));
    }

    private CachedToken fetchNewToken() {
        if (clientId == null || clientId.isBlank() || clientSecret == null || clientSecret.isBlank()) {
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

            if (response == null || response.accessToken() == null || response.accessToken().isBlank()) {
                throw new IllegalStateException("Identity provider returned an empty access token.");
            }

            long expiresIn = response.expiresIn() != null && response.expiresIn() > 0 ? response.expiresIn() : 300L;
            log.info("Acquired OAuth2 access token from {} (expiresIn={}s)", tokenUri, expiresIn);
            return new CachedToken(response.accessToken(), clock.instant().plusSeconds(expiresIn));
        } catch (RestClientException e) {
            log.error("Failed to obtain OAuth2 access token from {}: {}", tokenUri, e.getMessage());
            throw new IllegalStateException("Could not authenticate with Auth0: " + e.getMessage(), e);
        }
    }

    private String resolveTokenUri() {
        if (configuredTokenUri != null && !configuredTokenUri.isBlank()) {
            return configuredTokenUri.trim();
        }
        if (auth0Domain == null || auth0Domain.isBlank()) {
            throw new IllegalStateException("Property 'auth0.domain' is not configured.");
        }
        String normalized = auth0Domain.trim().replaceFirst("^https?://", "").replaceAll("/+$", "");
        return "https://" + normalized + "/oauth/token";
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
