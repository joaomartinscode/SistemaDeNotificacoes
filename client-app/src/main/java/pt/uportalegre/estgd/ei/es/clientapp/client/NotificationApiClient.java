package pt.uportalegre.estgd.ei.es.clientapp.client;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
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
import java.util.function.Supplier;

@Component
public class NotificationApiClient {

    public static final String CLIENT_APP_HEADER = "X-Client-App";

    private static final Logger log = LoggerFactory.getLogger(NotificationApiClient.class);

    @Value("${notification.api.base-url:http://localhost:8080}")
    private String baseUrl = "http://localhost:8080";

    @Value("${client.app.id:portal-academico}")
    private String clientAppId = "portal-academico";

    private RestClient restClient;

    public NotificationApiClient() {
    }

    public NotificationApiClient(RestClient restClient, String clientAppId) {
        this.restClient = restClient;
        this.clientAppId = clientAppId;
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
        return execute(() -> restClient.post()
                .uri("/api/v1/notifications")
                .header(CLIENT_APP_HEADER, clientAppId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(NotificationDTO.class), null);
    }

    public NotificationStatusDTO getStatus(Integer id) {
        return execute(() -> restClient.get()
                .uri("/api/v1/notifications/{id}/status", id)
                .header(CLIENT_APP_HEADER, clientAppId)
                .retrieve()
                .body(NotificationStatusDTO.class), id);
    }

    public NotificationDTO getResult(Integer id) {
        return execute(() -> restClient.get()
                .uri("/api/v1/notifications/{id}", id)
                .header(CLIENT_APP_HEADER, clientAppId)
                .retrieve()
                .body(NotificationDTO.class), id);
    }

    public List<NotificationDTO> listMyNotifications() {
        List<NotificationDTO> result = execute(() -> restClient.get()
                .uri("/api/v1/notifications?onlyMine=true")
                .header(CLIENT_APP_HEADER, clientAppId)
                .retrieve()
                .body(new ParameterizedTypeReference<>() {}), null);
        return result != null ? result : List.of();
    }

    private <T> T execute(Supplier<T> call, Integer lookupId) {
        try {
            return call.get();
        } catch (HttpClientErrorException e) {
            if (lookupId != null && e.getStatusCode() == HttpStatus.NOT_FOUND) {
                throw new NoSuchElementException("Notification not found with ID: " + lookupId);
            }
            log.warn("Notification API rejected request ({}): {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw new IllegalArgumentException("API error (" + e.getStatusCode().value() + "): " + e.getResponseBodyAsString(), e);
        } catch (HttpServerErrorException e) {
            log.error("Notification API server error ({}): {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw new IllegalStateException("Notification Service error (" + e.getStatusCode().value() + "). Check server logs for details.", e);
        } catch (RestClientException e) {
            log.error("Could not reach Notification Service API: {}", e.getMessage());
            throw new IllegalStateException("Could not connect to Notification Service.", e);
        }
    }
}
