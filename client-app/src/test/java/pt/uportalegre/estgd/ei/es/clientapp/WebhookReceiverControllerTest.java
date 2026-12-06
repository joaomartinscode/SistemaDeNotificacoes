package pt.uportalegre.estgd.ei.es.clientapp;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import pt.uportalegre.estgd.ei.es.clientapp.client.WebhookInbox;
import pt.uportalegre.estgd.ei.es.clientapp.controllers.WebhookReceiverController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(WebhookReceiverController.class)
@Import(WebhookInbox.class)
public class WebhookReceiverControllerTest {

    @Autowired
    private MockMvc mockMvc;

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
