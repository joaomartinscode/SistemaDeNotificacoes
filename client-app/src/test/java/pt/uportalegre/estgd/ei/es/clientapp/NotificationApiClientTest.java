package pt.uportalegre.estgd.ei.es.clientapp;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import pt.uportalegre.estgd.ei.es.clientapp.client.NotificationApiClient;
import pt.uportalegre.estgd.ei.es.clientapp.client.OAuth2TokenClient;
import pt.uportalegre.estgd.ei.es.clientapp.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.clientapp.dto.NotificationStatusDTO;
import pt.uportalegre.estgd.ei.es.clientapp.dto.RecipientDTO;

import java.util.List;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

public class NotificationApiClientTest {

    @Test
    void shouldCreateNotificationWithBearerTokenAndNoClientAppHeader() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8080");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OAuth2TokenClient tokenClient = mock(OAuth2TokenClient.class);
        when(tokenClient.getAccessToken()).thenReturn("valid-jwt-token");

        NotificationApiClient client = new NotificationApiClient(builder.build(), tokenClient);

        String responseJson = """
                {
                  "id": 7, "sourceApplication": "portal-academico", "subject": "Welcome",
                  "content": "Hello student", "channelType": "EMAIL", "status": "CREATED",
                  "priority": "HIGH", "attempts": 0, "maxAttempts": 3
                }
                """;

        server.expect(requestTo("http://localhost:8080/api/v1/notifications"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer valid-jwt-token"))
                .andExpect(headerDoesNotExist("X-Client-App"))
                .andRespond(withStatus(HttpStatus.ACCEPTED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(responseJson));

        NotificationDTO request = NotificationDTO.createRequest(
                "Welcome", "Hello student", "EMAIL", "HIGH",
                List.of(new RecipientDTO("student@uportalegre.pt", "TO"))
        );

        NotificationDTO created = client.createNotification(request);

        server.verify();
        assertEquals(7, created.id());
        assertEquals("portal-academico", created.sourceApplication());
    }

    @Test
    void shouldFetchNotificationStatusAndResultWithBearerToken() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8080");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OAuth2TokenClient tokenClient = mock(OAuth2TokenClient.class);
        when(tokenClient.getAccessToken()).thenReturn("portal-jwt");

        NotificationApiClient client = new NotificationApiClient(builder.build(), tokenClient);

        server.expect(requestTo("http://localhost:8080/api/v1/notifications/12/status"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer portal-jwt"))
                .andRespond(withSuccess(
                        "{\"id\":12,\"sourceApplication\":\"biblioteca\",\"channelType\":\"WEBHOOK\",\"priority\":\"NORMAL\",\"status\":\"SENT\",\"attempts\":1,\"maxAttempts\":3}",
                        MediaType.APPLICATION_JSON));

        server.expect(requestTo("http://localhost:8080/api/v1/notifications/12"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer portal-jwt"))
                .andRespond(withSuccess(
                        "{\"id\":12,\"sourceApplication\":\"biblioteca\",\"subject\":\"Book Ready\",\"content\":\"Pick up\",\"channelType\":\"WEBHOOK\",\"status\":\"SENT\",\"priority\":\"NORMAL\",\"attempts\":1,\"maxAttempts\":3,\"attemptsHistory\":[{\"id\":1,\"attemptNumber\":1,\"status\":\"SENT\"}]}",
                        MediaType.APPLICATION_JSON));

        NotificationStatusDTO status = client.getStatus(12);
        assertEquals("SENT", status.status());

        NotificationDTO result = client.getResult(12);
        server.verify();
        assertEquals("Book Ready", result.subject());
    }

    @Test
    void shouldRefreshTokenOnceOn401AndPropagate403Forbidden() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8080");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OAuth2TokenClient tokenClient = mock(OAuth2TokenClient.class);
        when(tokenClient.getAccessToken()).thenReturn("stale-jwt", "fresh-jwt", "biblioteca-jwt");

        NotificationApiClient client = new NotificationApiClient(builder.build(), tokenClient);

        server.expect(requestTo("http://localhost:8080/api/v1/notifications?onlyMine=false"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer stale-jwt"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        server.expect(requestTo("http://localhost:8080/api/v1/notifications?onlyMine=false"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer fresh-jwt"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        server.expect(requestTo("http://localhost:8080/api/v1/notifications?onlyMine=false"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer biblioteca-jwt"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertTrue(client.listNotifications(false).isEmpty());
        verify(tokenClient, times(1)).invalidateToken();

        assertThrows(HttpClientErrorException.Forbidden.class, () -> client.listNotifications(false));
        server.verify();
    }

    @Test
    void shouldThrowNoSuchElementExceptionOn404() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8080");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OAuth2TokenClient tokenClient = mock(OAuth2TokenClient.class);
        when(tokenClient.getAccessToken()).thenReturn("portal-jwt");

        NotificationApiClient client = new NotificationApiClient(builder.build(), tokenClient);

        server.expect(requestTo("http://localhost:8080/api/v1/notifications/999/status"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThrows(NoSuchElementException.class, () -> client.getStatus(999));
        server.verify();
    }
}
