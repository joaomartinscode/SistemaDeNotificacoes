package pt.uportalegre.estgd.ei.es.clientapp;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pt.uportalegre.estgd.ei.es.clientapp.client.NotificationApiClient;
import pt.uportalegre.estgd.ei.es.clientapp.client.WebhookInbox;
import pt.uportalegre.estgd.ei.es.clientapp.controllers.ClientNotificationController;
import pt.uportalegre.estgd.ei.es.clientapp.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.clientapp.dto.NotificationStatusDTO;
import pt.uportalegre.estgd.ei.es.clientapp.dto.RecipientDTO;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ClientNotificationController.class)
public class ClientNotificationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private NotificationApiClient notificationApiClient;

    @MockitoBean
    private WebhookInbox webhookInbox;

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

        when(notificationApiClient.listMyNotifications()).thenReturn(List.of(dto));
        when(webhookInbox.findAll()).thenReturn(List.of());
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
}
