package pt.uportalegre.estgd.ei.es.clientapp.client;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import pt.uportalegre.estgd.ei.es.clientapp.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.clientapp.dto.NotificationStatusDTO;

import java.time.Duration;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Function;

@Component
public class NotificationApiClient {

    private static final Logger log = LoggerFactory.getLogger(NotificationApiClient.class);

    @Value("${notification.api.base-url:http://localhost:8080}")
    private String baseUrl;

    @Autowired
    private OAuth2TokenClient tokenClient;

    private RestClient restClient;

    public NotificationApiClient() {
    }

    public NotificationApiClient(RestClient restClient, OAuth2TokenClient tokenClient) {
        this.restClient = restClient;
        this.tokenClient = tokenClient;
    }

    @PostConstruct
    public void init() {
        if (this.restClient == null) {
            SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
            requestFactory.setConnectTimeout(Duration.ofSeconds(3));
            requestFactory.setReadTimeout(Duration.ofSeconds(5));
            this.restClient = RestClient.builder()
                    .baseUrl(baseUrl)
                    .requestFactory(requestFactory)
                    .build();
        }
    }

    public NotificationDTO createNotification(NotificationDTO request) {
        return execute(token -> restClient.post()
                .uri("/api/v1/notifications")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(NotificationDTO.class), null);
    }

    public NotificationStatusDTO getStatus(Integer id) {
        return execute(token -> restClient.get()
                .uri("/api/v1/notifications/{id}/status", id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .body(NotificationStatusDTO.class), id);
    }

    public NotificationDTO getResult(Integer id) {
        return execute(token -> restClient.get()
                .uri("/api/v1/notifications/{id}", id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .body(NotificationDTO.class), id);
    }

    public List<NotificationDTO> listNotifications(boolean onlyMine) {
        List<NotificationDTO> result = execute(token -> restClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/api/v1/notifications")
                        .queryParam("onlyMine", onlyMine)
                        .build())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .body(new ParameterizedTypeReference<>() {}), null);
        if (result == null) {
            return List.of();
        }
        return result;
    }

    private <T> T execute(Function<String, T> call, Integer lookupId) {
        try {
            return invokeCall(call, lookupId);
        } catch (HttpClientErrorException.Unauthorized firstAttemptError) {
            log.warn("API returned 401 Unauthorized; refreshing token and retrying once.");
            tokenClient.invalidateToken();
            try {
                return invokeCall(call, lookupId);
            } catch (HttpClientErrorException.Unauthorized secondAttemptError) {
                log.warn("API rejected authentication (401): {}", secondAttemptError.getResponseBodyAsString());
                throw secondAttemptError;
            }
        }
    }

    private <T> T invokeCall(Function<String, T> call, Integer lookupId) {
        String token = tokenClient.getAccessToken();
        try {
            return call.apply(token);
        } catch (HttpClientErrorException.Unauthorized e) {
            throw e;
        } catch (HttpClientErrorException.Forbidden e) {
            log.warn("API denied access (403): {}", e.getResponseBodyAsString());
            throw e;
        } catch (HttpClientErrorException e) {
            if (lookupId != null && e.getStatusCode() == HttpStatus.NOT_FOUND) {
                throw new NoSuchElementException("Notification not found with ID: " + lookupId);
            }
            log.warn("Notification API rejected request ({}): {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw new IllegalArgumentException("API error (" + e.getStatusCode().value() + "): " + e.getResponseBodyAsString(), e);
        } catch (HttpServerErrorException e) {
            log.error("Notification API server error ({}): {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw new IllegalStateException("Notification Service error (" + e.getStatusCode().value() + ").", e);
        } catch (RestClientException e) {
            log.error("Could not reach Notification Service API: {}", e.getMessage());
            throw new IllegalStateException("Could not connect to Notification Service.", e);
        }
    }
}
