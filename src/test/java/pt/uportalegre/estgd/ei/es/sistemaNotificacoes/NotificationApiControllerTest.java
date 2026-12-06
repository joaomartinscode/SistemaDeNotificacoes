package pt.uportalegre.estgd.ei.es.sistemaNotificacoes;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.controllers.api.NotificationApiController;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.ChannelType;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.DeliveryStatus;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Priority;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.NotificationAttemptDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.RecipientDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.services.NotificationService;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(NotificationApiController.class)
public class NotificationApiControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private NotificationService notificationService;

    private NotificationDTO sampleNotification(Integer id, String sourceApp, DeliveryStatus status) {
        LocalDateTime now = LocalDateTime.of(2026, 12, 5, 22, 0, 0);
        return new NotificationDTO(
                id,
                sourceApp,
                "Exam Notice",
                "Exam starts at 10:00",
                ChannelType.EMAIL,
                status,
                Priority.HIGH,
                now,
                now,
                status == DeliveryStatus.SENT ? now.plusSeconds(2) : null,
                null,
                List.of(new RecipientDTO("student@uportalegre.pt", "TO")),
                Map.of("subject", "Exam Notice"),
                status == DeliveryStatus.SENT ? 1 : 0,
                3,
                status == DeliveryStatus.SENT
                        ? List.of(new NotificationAttemptDTO(1, 1, now.plusSeconds(2), DeliveryStatus.SENT, null))
                        : List.of()
        );
    }

    @Test
    void shouldAcceptNotificationFromExternalClientApplication() throws Exception {
        NotificationDTO created = sampleNotification(10, "portal-academico", DeliveryStatus.CREATED);
        when(notificationService.processNotification(any(NotificationDTO.class))).thenReturn(created);

        String requestBody = """
                {
                  "channelType": "EMAIL",
                  "priority": "HIGH",
                  "subject": "Exam Notice",
                  "content": "Exam starts at 10:00",
                  "recipients": [
                    { "destination": "student@uportalegre.pt", "type": "TO" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/notifications")
                        .header("X-Client-App", "portal-academico")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "/api/v1/notifications/10"))
                .andExpect(jsonPath("$.id").value(10))
                .andExpect(jsonPath("$.sourceApplication").value("portal-academico"))
                .andExpect(jsonPath("$.status").value("CREATED"));
    }

    @Test
    void shouldRejectNotificationWhenClientAppHeaderIsMissing() throws Exception {
        String requestBody = """
                {
                  "channelType": "EMAIL",
                  "content": "Hello",
                  "recipients": [
                    { "destination": "student@uportalegre.pt", "type": "TO" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/notifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Header X-Client-App is required."));
    }

    @Test
    void shouldRejectInvalidNotificationPayloadWithSpringValidation() throws Exception {
        String invalidBody = """
                {
                  "channelType": "EMAIL",
                  "content": "",
                  "recipients": []
                }
                """;

        mockMvc.perform(post("/api/v1/notifications")
                        .header("X-Client-App", "biblioteca")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid notification request."))
                .andExpect(jsonPath("$.details").isArray());
    }

    @Test
    void shouldReturnNotificationStatusSummary() throws Exception {
        NotificationDTO dto = sampleNotification(15, "biblioteca", DeliveryStatus.SENT);
        when(notificationService.findById(15)).thenReturn(dto);

        mockMvc.perform(get("/api/v1/notifications/15/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(15))
                .andExpect(jsonPath("$.sourceApplication").value("biblioteca"))
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.attempts").value(1))
                .andExpect(jsonPath("$.content").doesNotExist());
    }

    @Test
    void shouldReturnFullProcessingResult() throws Exception {
        NotificationDTO dto = sampleNotification(15, "biblioteca", DeliveryStatus.SENT);
        when(notificationService.findById(15)).thenReturn(dto);

        mockMvc.perform(get("/api/v1/notifications/15"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(15))
                .andExpect(jsonPath("$.sourceApplication").value("biblioteca"))
                .andExpect(jsonPath("$.content").value("Exam starts at 10:00"))
                .andExpect(jsonPath("$.attemptsHistory[0].attemptNumber").value(1))
                .andExpect(jsonPath("$.attemptsHistory[0].status").value("SENT"));
    }

    @Test
    void shouldReturn404WhenNotificationNotFound() throws Exception {
        when(notificationService.findById(999)).thenThrow(new NoSuchElementException("Notification not found with ID: 999"));

        mockMvc.perform(get("/api/v1/notifications/999/status"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Notification not found with ID: 999"));

        mockMvc.perform(get("/api/v1/notifications/999"))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldFilterNotificationsByClientApplication() throws Exception {
        NotificationDTO dto = sampleNotification(20, "biblioteca", DeliveryStatus.CREATED);
        when(notificationService.findBySourceApplication("biblioteca")).thenReturn(List.of(dto));

        mockMvc.perform(get("/api/v1/notifications")
                        .param("onlyMine", "true")
                        .header("X-Client-App", "biblioteca"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(20))
                .andExpect(jsonPath("$[0].sourceApplication").value("biblioteca"));

        verify(notificationService).findBySourceApplication("biblioteca");
    }
}
