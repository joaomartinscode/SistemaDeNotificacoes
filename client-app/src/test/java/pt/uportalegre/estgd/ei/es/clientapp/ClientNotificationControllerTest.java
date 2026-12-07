package pt.uportalegre.estgd.ei.es.clientapp;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.HttpClientErrorException;
import pt.uportalegre.estgd.ei.es.clientapp.client.NotificationApiClient;
import pt.uportalegre.estgd.ei.es.clientapp.client.WebhookInbox;
import pt.uportalegre.estgd.ei.es.clientapp.controllers.ClientNotificationController;
import pt.uportalegre.estgd.ei.es.clientapp.controllers.WebhookReceiverController;
import pt.uportalegre.estgd.ei.es.clientapp.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.clientapp.dto.NotificationStatusDTO;
import pt.uportalegre.estgd.ei.es.clientapp.dto.RecipientDTO;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({ClientNotificationController.class, WebhookReceiverController.class})
@Import(WebhookInbox.class)
public class ClientNotificationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private NotificationApiClient notificationApiClient;

    @Test
    void shouldRenderListFormDetailAndStatusTemplates() throws Exception {
        LocalDateTime now = LocalDateTime.of(2026, 12, 5, 23, 0);
        NotificationDTO dto = new NotificationDTO(
                1, "portal-academico", "Test Subject", "Hello world",
                "EMAIL", "SENT", "HIGH", now, now, now, null,
                List.of(new RecipientDTO("student@uportalegre.pt", "TO")),
                Map.of("subject", "Test Subject"), 1, 3, List.of()
        );
        NotificationStatusDTO statusDto = new NotificationStatusDTO(
                1, "portal-academico", "EMAIL", "HIGH", "SENT", 1, 3, now, now, now, null
        );

        when(notificationApiClient.listNotifications(false)).thenReturn(List.of(dto));
        when(notificationApiClient.getResult(1)).thenReturn(dto);
        when(notificationApiClient.getStatus(1)).thenReturn(statusDto);

        mockMvc.perform(get("/"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/notifications"));

        mockMvc.perform(get("/notifications"))
                .andExpect(status().isOk())
                .andExpect(view().name("list"));

        mockMvc.perform(get("/notifications/new"))
                .andExpect(status().isOk())
                .andExpect(view().name("form"));

        mockMvc.perform(get("/notifications/1"))
                .andExpect(status().isOk())
                .andExpect(view().name("detail"));

        mockMvc.perform(get("/notifications/1/status"))
                .andExpect(status().isOk())
                .andExpect(view().name("status"));
    }

    @Test
    void shouldRenderClearForbiddenMessageWhenClientLacksReadPermission() throws Exception {
        HttpClientErrorException forbidden = HttpClientErrorException.create(
                HttpStatus.FORBIDDEN, "Forbidden", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);

        when(notificationApiClient.listNotifications(false)).thenThrow(forbidden);
        when(notificationApiClient.getResult(10)).thenThrow(forbidden);

        mockMvc.perform(get("/notifications"))
                .andExpect(status().isOk())
                .andExpect(view().name("list"))
                .andExpect(model().attributeExists("forbiddenError"))
                .andExpect(model().attribute("notifications", List.of()));

        mockMvc.perform(get("/notifications/10"))
                .andExpect(status().isOk())
                .andExpect(view().name("list"))
                .andExpect(model().attributeExists("forbiddenError"));
    }

    @Test
    void shouldSetFlashSuccessWhenNotificationIsAccepted() throws Exception {
        LocalDateTime now = LocalDateTime.of(2026, 12, 6, 19, 0);
        NotificationDTO created = new NotificationDTO(
                42, "biblioteca", "Book Due", "Please return book",
                "EMAIL", "CREATED", "NORMAL", now, now, null, null,
                List.of(new RecipientDTO("student@uportalegre.pt", "TO")),
                Map.of(), 0, 3, List.of()
        );
        when(notificationApiClient.createNotification(any(NotificationDTO.class))).thenReturn(created);

        mockMvc.perform(post("/notifications/send")
                        .param("channelType", "EMAIL")
                        .param("priority", "NORMAL")
                        .param("to", "student@uportalegre.pt")
                        .param("subject", "Book Due")
                        .param("content", "Please return book"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/notifications/42"))
                .andExpect(flash().attributeExists("success"));
    }

    @Test
    void shouldReceiveAndStoreIncomingWebhookNotification() throws Exception {
        String webhookBody = """
                {
                  "notificationId": 55,
                  "sourceApplication": "portal-academico",
                  "channelType": "WEBHOOK",
                  "priority": "HIGH",
                  "subject": "Room Change",
                  "content": "Moved to Lab 3"
                }
                """;

        mockMvc.perform(post("/webhook/notifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("received"))
                .andExpect(jsonPath("$.notificationId").value(55));

        mockMvc.perform(get("/webhook/notifications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].notificationId").value(55))
                .andExpect(jsonPath("$[0].sourceApplication").value("portal-academico"))
                .andExpect(jsonPath("$[0].subject").value("Room Change"));
    }
}
