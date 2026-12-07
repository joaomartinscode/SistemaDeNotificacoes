package pt.uportalegre.estgd.ei.es.sistemaNotificacoes;

import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.email.EmailBounceDetector;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.email.EmailDeliveryChannel;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.webhook.WebhookDeliveryChannel;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.ChannelType;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Notification;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Priority;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.EmailNotificationRequestDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.NotificationRequestDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.RecipientDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.WebhookNotificationRequestDTO;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

public class DeliveryChannelsTest {

    static class TestableEmailDeliveryChannel extends EmailDeliveryChannel {
        final List<Long> sleepCalls = new ArrayList<>();

        TestableEmailDeliveryChannel(int maxSendAttempts, long initialBackoffMs, long maxBackoffMs, long maxGlobalPauseMs) {
            super(maxSendAttempts, initialBackoffMs, maxBackoffMs, maxGlobalPauseMs);
        }

        @Override
        protected void sleepMillis(long millis) {
            sleepCalls.add(millis);
        }

        long currentGlobalPauseMs() {
            return getGlobalPauseMs();
        }

        void assignMailSender(JavaMailSender sender) {
            setMailSender(sender);
        }
    }

    static class TestableBounceDetector extends EmailBounceDetector {
        List<String> parseHeaders(Message[] messages) {
            return extractFailedRecipients(messages);
        }
    }

    private Notification createEmailNotification() {
        List<RecipientDTO> recipients = List.of(
                new RecipientDTO("user1@uportalegre.pt", "TO"),
                new RecipientDTO("bananas@uportalegre.pt", "CC")
        );
        Notification n = new Notification("Subject", "Body", ChannelType.EMAIL, recipients);
        n.setId(1);
        return n;
    }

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
    void shouldBuildEmailNotificationRequestFromRequestParamsUsingInheritance() {
        Map<String, String> params = Map.of(
                "to", "a@uportalegre.pt, b@uportalegre.pt",
                "cc", "c@uportalegre.pt",
                "bcc", "d@uportalegre.pt",
                "subject", "Aviso"
        );

        NotificationRequestDTO req = NotificationRequestDTO.fromRequestParams(
                ChannelType.EMAIL,
                Priority.HIGH,
                "Mensagem de teste",
                params
        );

        assertInstanceOf(EmailNotificationRequestDTO.class, req);
        NotificationDTO dto = req.toNotificationDTO();
        assertEquals(ChannelType.EMAIL, dto.channelType());
        assertEquals(Priority.HIGH, dto.priority());
        assertEquals("Aviso", dto.subject());
        assertEquals("Mensagem de teste", dto.content());
        assertEquals(4, dto.recipients().size());
    }

    @Test
    void shouldRetryIterativelyWithIncreasingBackoffAndActivateGlobalPauseOnThrottle() {
        TestableEmailDeliveryChannel channel = new TestableEmailDeliveryChannel(3, 4500L, 30000L, 20000L);
        JavaMailSender mailSender = mock(JavaMailSender.class);
        channel.assignMailSender(mailSender);

        MimeMessage mime1 = new MimeMessage(Session.getInstance(new Properties()));
        MimeMessage mime2 = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mime1, mime2);

        AtomicInteger sendCalls = new AtomicInteger(0);
        doAnswer(invocation -> {
            int call = sendCalls.incrementAndGet();
            if (call <= 2) {
                throw new MailSendException("421 4.7.0 Too many simultaneous connections. Try again later.");
            }
            return null;
        }).when(mailSender).send(any(MimeMessage.class));

        channel.send(createEmailNotification());

        assertEquals(3, sendCalls.get());
        assertEquals(List.of(4500L, 9000L), channel.sleepCalls);
        assertEquals(4500L, channel.currentGlobalPauseMs());

        channel.sleepCalls.clear();
        channel.send(createEmailNotification());

        assertEquals(List.of(4500L), channel.sleepCalls);
        assertEquals(2250L, channel.currentGlobalPauseMs());
    }

    @Test
    void shouldExtractXFailedRecipientsFromBounceMessageHeaders() throws Exception {
        Session session = Session.getInstance(new Properties());
        MimeMessage bounce = new MimeMessage(session);
        bounce.addHeader("X-Failed-Recipients", "bananas@uportalegre.pt, outro@uportalegre.pt");

        List<String> failed = new TestableBounceDetector().parseHeaders(new Message[]{bounce});
        assertEquals(List.of("bananas@uportalegre.pt", "outro@uportalegre.pt"), failed);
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
