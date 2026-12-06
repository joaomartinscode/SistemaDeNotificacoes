package pt.uportalegre.estgd.ei.es.sistemaNotificacoes;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.webhook.WebhookDeliveryChannel;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.ChannelType;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Notification;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Priority;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.NotificationRequestDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.RecipientDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.WebhookNotificationRequestDTO;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

public class WebhookDeliveryChannelTest {

    private Notification createWebhookNotification(String url) {
        Notification notification = new Notification(
                "Exam Alert",
                "Room changed to B12",
                ChannelType.WEBHOOK,
                List.of(new RecipientDTO(url, "WEBHOOK"))
        );
        notification.setId(42);
        notification.setPriority(Priority.HIGH);
        notification.setSourceApplication("portal-academico");
        return notification;
    }

    @Test
    void shouldSupportOnlyWebhookChannel() {
        WebhookDeliveryChannel channel = new WebhookDeliveryChannel(3000, 5000);

        assertTrue(channel.supports(ChannelType.WEBHOOK));
        assertFalse(channel.supports(ChannelType.EMAIL));
    }

    @Test
    void shouldBuildWebhookNotificationRequestFromRequestParams() {
        Map<String, String> params = Map.of(
                "webhookUrl", "http://localhost:8081/webhook/notifications",
                "subject", "Library Alert"
        );

        NotificationRequestDTO req = NotificationRequestDTO.fromRequestParams(
                ChannelType.WEBHOOK,
                Priority.HIGH,
                "Book due tomorrow",
                params
        );

        assertInstanceOf(WebhookNotificationRequestDTO.class, req);
        NotificationDTO dto = req.toNotificationDTO();
        assertEquals(ChannelType.WEBHOOK, dto.channelType());
        assertEquals(Priority.HIGH, dto.priority());
        assertEquals("Library Alert", dto.subject());
        assertEquals("Book due tomorrow", dto.content());
        assertEquals(1, dto.recipients().size());
        assertEquals("http://localhost:8081/webhook/notifications", dto.recipients().get(0).destination());
    }

    @Test
    void shouldRejectInvalidWebhookUrlDuringValidation() {
        WebhookDeliveryChannel channel = new WebhookDeliveryChannel(3000, 5000);

        Notification ftpNotification = createWebhookNotification("ftp://invalid.local/hook");
        assertThrows(IllegalArgumentException.class, () -> channel.validate(ftpNotification));

        Notification malformedNotification = createWebhookNotification("not-a-valid-url");
        assertThrows(IllegalArgumentException.class, () -> channel.validate(malformedNotification));
    }

    @Test
    void shouldDeliverWebhookSuccessfullyOn2xxResponse() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        WebhookDeliveryChannel channel = new WebhookDeliveryChannel(builder.build());

        String targetUrl = "http://localhost:8082/webhook/notifications";
        server.expect(requestTo(targetUrl))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.notificationId").value(42))
                .andExpect(jsonPath("$.sourceApplication").value("portal-academico"))
                .andExpect(jsonPath("$.channelType").value("WEBHOOK"))
                .andExpect(jsonPath("$.priority").value("HIGH"))
                .andExpect(jsonPath("$.subject").value("Exam Alert"))
                .andExpect(jsonPath("$.content").value("Room changed to B12"))
                .andRespond(withSuccess("{\"status\":\"received\"}", MediaType.APPLICATION_JSON));

        Notification notification = createWebhookNotification(targetUrl);
        channel.send(notification);

        server.verify();
        assertNotNull(notification.getPayload().get("webhookResponses"));
        assertNull(notification.getPayload().get("failedRecipients"));
    }

    @Test
    void shouldThrowAndRecordFailedRecipientsWhenWebhookEndpointReturnsError() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        WebhookDeliveryChannel channel = new WebhookDeliveryChannel(builder.build());

        String targetUrl = "http://localhost:8082/webhook/notifications";
        server.expect(requestTo(targetUrl))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("Server down"));

        Notification notification = createWebhookNotification(targetUrl);
        RuntimeException ex = assertThrows(RuntimeException.class, () -> channel.send(notification));

        server.verify();
        assertTrue(ex.getMessage().contains("Webhook delivery failed"));
        assertEquals(List.of(targetUrl), notification.getPayload().get("failedRecipients"));
    }
}
