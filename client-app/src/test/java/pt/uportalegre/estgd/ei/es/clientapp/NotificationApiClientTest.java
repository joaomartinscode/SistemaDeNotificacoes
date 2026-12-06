package pt.uportalegre.estgd.ei.es.clientapp;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import pt.uportalegre.estgd.ei.es.clientapp.client.NotificationApiClient;
import pt.uportalegre.estgd.ei.es.clientapp.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.clientapp.dto.NotificationStatusDTO;
import pt.uportalegre.estgd.ei.es.clientapp.dto.RecipientDTO;

import java.util.List;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

public class NotificationApiClientTest {

    @Test
    void shouldCreateNotificationWithClientAppHeader() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8080");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        NotificationApiClient client = new NotificationApiClient(builder.build(), "portal-academico");

        String responseJson = """
                {
                  "id": 7,
                  "sourceApplication": "portal-academico",
                  "subject": "Welcome",
                  "content": "Hello student",
                  "channelType": "EMAIL",
                  "status": "CREATED",
                  "priority": "HIGH",
                  "attempts": 0,
                  "maxAttempts": 3
                }
                """;

        server.expect(requestTo("http://localhost:8080/api/v1/notifications"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Client-App", "portal-academico"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andRespond(withStatus(HttpStatus.ACCEPTED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(responseJson));

        NotificationDTO request = NotificationDTO.createRequest(
                "Welcome",
                "Hello student",
                "EMAIL",
                "HIGH",
                List.of(new RecipientDTO("student@uportalegre.pt", "TO"))
        );

        NotificationDTO created = client.createNotification(request);

        server.verify();
        assertEquals(7, created.id());
        assertEquals("portal-academico", created.sourceApplication());
        assertEquals("CREATED", created.status());
    }

    @Test
    void shouldFetchNotificationStatusAndResult() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8080");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        NotificationApiClient client = new NotificationApiClient(builder.build(), "biblioteca");

        String statusJson = """
                {
                  "id": 12,
                  "sourceApplication": "biblioteca",
                  "channelType": "WEBHOOK",
                  "priority": "NORMAL",
                  "status": "SENT",
                  "attempts": 1,
                  "maxAttempts": 3
                }
                """;

        server.expect(requestTo("http://localhost:8080/api/v1/notifications/12/status"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Client-App", "biblioteca"))
                .andRespond(withSuccess(statusJson, MediaType.APPLICATION_JSON));

        String resultJson = """
                {
                  "id": 12,
                  "sourceApplication": "biblioteca",
                  "subject": "Book Ready",
                  "content": "Pick up at desk",
                  "channelType": "WEBHOOK",
                  "status": "SENT",
                  "priority": "NORMAL",
                  "attempts": 1,
                  "maxAttempts": 3,
                  "attemptsHistory": [
                    { "id": 1, "attemptNumber": 1, "status": "SENT" }
                  ]
                }
                """;

        server.expect(requestTo("http://localhost:8080/api/v1/notifications/12"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Client-App", "biblioteca"))
                .andRespond(withSuccess(resultJson, MediaType.APPLICATION_JSON));

        NotificationStatusDTO status = client.getStatus(12);
        assertEquals(12, status.id());
        assertEquals("SENT", status.status());
        assertEquals("biblioteca", status.sourceApplication());

        NotificationDTO result = client.getResult(12);
        server.verify();
        assertEquals("Book Ready", result.subject());
        assertEquals(1, result.attemptsHistory().size());
    }

    @Test
    void shouldThrowNoSuchElementExceptionOn404() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8080");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        NotificationApiClient client = new NotificationApiClient(builder.build(), "portal-academico");

        server.expect(requestTo("http://localhost:8080/api/v1/notifications/999/status"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).body("{\"error\":\"Not found\"}"));

        assertThrows(NoSuchElementException.class, () -> client.getStatus(999));
        server.verify();
    }
}
