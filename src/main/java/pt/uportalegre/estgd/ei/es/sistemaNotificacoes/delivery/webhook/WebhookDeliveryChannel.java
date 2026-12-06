package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.webhook;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.DeliveryChannel;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.ChannelType;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Notification;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Priority;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.RecipientDTO;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

@Component
public class WebhookDeliveryChannel implements DeliveryChannel {

    private static final Logger log = LoggerFactory.getLogger(WebhookDeliveryChannel.class);
    private static final Set<String> RESERVED_PAYLOAD_KEYS = Set.of(
            "subject", "recipients", "failedRecipients", "webhookResponses"
    );

    @Value("${notification.webhook.connect-timeout-ms:3000}")
    private int connectTimeoutMs = 3000;

    @Value("${notification.webhook.read-timeout-ms:5000}")
    private int readTimeoutMs = 5000;

    private RestClient restClient;

    public WebhookDeliveryChannel() {
    }

    public WebhookDeliveryChannel(int connectTimeoutMs, int readTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        init();
    }

    public WebhookDeliveryChannel(RestClient restClient) {
        this.restClient = restClient;
    }

    @PostConstruct
    public void init() {
        if (this.restClient == null) {
            SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
            requestFactory.setConnectTimeout(Duration.ofMillis(connectTimeoutMs));
            requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
            this.restClient = RestClient.builder()
                    .requestFactory(requestFactory)
                    .build();
        }
    }

    @Override
    public boolean supports(ChannelType channelType) {
        return channelType == ChannelType.WEBHOOK;
    }

    @Override
    public void validate(Notification notification) {
        DeliveryChannel.super.validate(notification);
        for (RecipientDTO recipient : notification.getRecipients()) {
            validateWebhookUrl(recipient.destination());
        }
    }

    @Override
    public void send(Notification notification) {
        validate(notification);

        Map<String, Object> body = buildWebhookBody(notification);
        Map<String, String> responses = new LinkedHashMap<>();
        List<String> failedUrls = new ArrayList<>();
        List<String> errorDetails = new ArrayList<>();

        for (RecipientDTO recipient : notification.getRecipients()) {
            String targetUrl = recipient.destination().trim();
            try {
                log.info("Sending webhook notification #{} to {}", notification.getId(), targetUrl);

                ResponseEntity<String> response = restClient.post()
                        .uri(targetUrl)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body)
                        .retrieve()
                        .toEntity(String.class);

                int statusCode = response.getStatusCode().value();
                responses.put(targetUrl, "HTTP " + statusCode);
                log.info("Webhook notification #{} delivered to {} (HTTP {})",
                        notification.getId(), targetUrl, statusCode);
            } catch (Exception e) {
                failedUrls.add(targetUrl);
                String reason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                responses.put(targetUrl, "ERROR: " + reason);
                errorDetails.add(targetUrl + " -> " + reason);
                log.error("Webhook delivery failed for notification #{} to {}: {}",
                        notification.getId(), targetUrl, reason);
            }
        }

        notification.getPayload().put("webhookResponses", responses);

        if (!failedUrls.isEmpty()) {
            notification.getPayload().put("failedRecipients", failedUrls);
            throw new RuntimeException("Webhook delivery failed: " + String.join("; ", errorDetails));
        }

        notification.getPayload().remove("failedRecipients");
    }

    private void validateWebhookUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new IllegalArgumentException("Webhook URL is required.");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid webhook URL: " + rawUrl, e);
        }
        String scheme = uri.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
            throw new IllegalArgumentException("Webhook URL must use http or https: " + rawUrl);
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalArgumentException("Webhook URL must have a valid host: " + rawUrl);
        }
    }

    private Map<String, Object> buildWebhookBody(Notification notification) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("notificationId", notification.getId());
        body.put("sourceApplication", notification.getSourceApplication());
        body.put("channelType", notification.getChannelType().name());
        body.put("priority", notification.getPriority() != null ? notification.getPriority().name() : Priority.NORMAL.name());
        body.put("subject", notification.getSubject());
        body.put("content", notification.getContent());
        body.put("createdAt", notification.getCreatedAt() != null ? notification.getCreatedAt().toString() : null);
        body.put("deliveredAt", LocalDateTime.now().toString());

        Map<String, Object> metadata = new LinkedHashMap<>();
        if (notification.getPayload() != null) {
            for (Map.Entry<String, Object> entry : notification.getPayload().entrySet()) {
                if (!RESERVED_PAYLOAD_KEYS.contains(entry.getKey())) {
                    metadata.put(entry.getKey(), entry.getValue());
                }
            }
        }
        if (!metadata.isEmpty()) {
            body.put("metadata", metadata);
        }
        return body;
    }
}
