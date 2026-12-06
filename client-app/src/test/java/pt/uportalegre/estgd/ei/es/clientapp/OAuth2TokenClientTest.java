package pt.uportalegre.estgd.ei.es.clientapp;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import pt.uportalegre.estgd.ei.es.clientapp.client.OAuth2TokenClient;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

public class OAuth2TokenClientTest {

    private static class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advanceSeconds(long seconds) {
            current.updateAndGet(t -> t.plusSeconds(seconds));
        }

        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return current.get(); }
    }

    @Test
    void shouldCacheTokenUntilRefreshSkewAndRefreshWhenExpiringOrInvalidated() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        MutableClock clock = new MutableClock(Instant.parse("2026-12-06T20:00:00Z"));

        OAuth2TokenClient tokenClient = new OAuth2TokenClient(
                builder.build(),
                "https://mock-auth0.local/oauth/token",
                "https://sistema-notificacoes-api",
                "client-id-1",
                "client-secret-1",
                30,
                clock
        );

        server.expect(once(), requestTo("https://mock-auth0.local/oauth/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.grant_type").value("client_credentials"))
                .andExpect(jsonPath("$.client_id").value("client-id-1"))
                .andExpect(jsonPath("$.client_secret").value("client-secret-1"))
                .andExpect(jsonPath("$.audience").value("https://sistema-notificacoes-api"))
                .andRespond(withSuccess(
                        "{\"access_token\":\"jwt-token-1\",\"token_type\":\"Bearer\",\"expires_in\":120}",
                        MediaType.APPLICATION_JSON
                ));
        server.expect(once(), requestTo("https://mock-auth0.local/oauth/token"))
                .andRespond(withSuccess(
                        "{\"access_token\":\"jwt-token-2\",\"token_type\":\"Bearer\",\"expires_in\":300}",
                        MediaType.APPLICATION_JSON
                ));
        server.expect(once(), requestTo("https://mock-auth0.local/oauth/token"))
                .andRespond(withSuccess(
                        "{\"access_token\":\"jwt-token-3\",\"token_type\":\"Bearer\",\"expires_in\":300}",
                        MediaType.APPLICATION_JSON
                ));

        assertEquals("jwt-token-1", tokenClient.getAccessToken());
        clock.advanceSeconds(60);
        assertEquals("jwt-token-1", tokenClient.getAccessToken());

        clock.advanceSeconds(35);
        assertEquals("jwt-token-2", tokenClient.getAccessToken());

        tokenClient.invalidateToken();
        assertEquals("jwt-token-3", tokenClient.getAccessToken());

        server.verify();
    }

    @Test
    void shouldThrowIllegalStateExceptionWhenIdpRejectsCredentials() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        OAuth2TokenClient tokenClient = new OAuth2TokenClient(
                builder.build(),
                "https://mock-auth0.local/oauth/token",
                "https://sistema-notificacoes-api",
                "bad-id",
                "bad-secret",
                30,
                Clock.systemUTC()
        );

        server.expect(once(), requestTo("https://mock-auth0.local/oauth/token"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"access_denied\"}"));

        assertThrows(IllegalStateException.class, tokenClient::getAccessToken);
        server.verify();
    }
}
