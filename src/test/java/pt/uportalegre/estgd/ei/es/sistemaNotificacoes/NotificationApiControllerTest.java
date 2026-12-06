package pt.uportalegre.estgd.ei.es.sistemaNotificacoes;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.SecurityContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.controllers.api.NotificationApiController;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.ChannelType;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.DeliveryStatus;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Priority;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.NotificationAttemptDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.RecipientDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security.SecurityConfig;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security.SpringSecurityClientIdentityProvider;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.services.NotificationService;

import java.time.Instant;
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
@Import({
        SecurityConfig.class,
        SpringSecurityClientIdentityProvider.class,
        NotificationApiControllerTest.TestSecurityConfig.class
})
@TestPropertySource(properties = {
        "auth0.issuer-uri=https://mock-idp.local/",
        "auth0.jwk-set-uri=https://mock-idp.local/.well-known/jwks.json",
        "auth0.audience=https://sistema-notificacoes-api",
        "notification.security.jwks-warmup-enabled=false"
})
public class NotificationApiControllerTest {

    private static final RSAKey VALID_KEY = TestJwtHelper.generateRsaKey("valid-key-1");
    private static final RSAKey FOREIGN_KEY = TestJwtHelper.generateRsaKey("foreign-key-2");

    private static final String VALID_REQUEST_BODY = """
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

    @TestConfiguration
    static class TestSecurityConfig {
        @Bean
        @Primary
        JwtDecoder testJwtDecoder() {
            ImmutableJWKSet<SecurityContext> jwkSource = new ImmutableJWKSet<>(new JWKSet(VALID_KEY.toPublicJWK()));
            return SecurityConfig.buildJwtDecoder(jwkSource, TestJwtHelper.TEST_ISSUER, TestJwtHelper.TEST_AUDIENCE);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private NotificationService notificationService;

    private String tokenForBiblioteca() {
        return TestJwtHelper.createSignedToken(
                VALID_KEY, TestJwtHelper.TEST_ISSUER, TestJwtHelper.TEST_AUDIENCE,
                "client-biblioteca-id", "biblioteca",
                List.of("notifications:create"), Instant.now().plusSeconds(300)
        );
    }

    private String tokenForPortalAcademico() {
        return TestJwtHelper.createSignedToken(
                VALID_KEY, TestJwtHelper.TEST_ISSUER, TestJwtHelper.TEST_AUDIENCE,
                "client-portal-id", "portal-academico",
                List.of("notifications:create", "notifications:read"), Instant.now().plusSeconds(300)
        );
    }

    private NotificationDTO sampleNotification(Integer id, String sourceApp, DeliveryStatus status) {
        LocalDateTime now = LocalDateTime.of(2026, 12, 5, 22, 0, 0);
        return new NotificationDTO(
                id, sourceApp, "Exam Notice", "Exam starts at 10:00",
                ChannelType.EMAIL, status, Priority.HIGH, now, now,
                status == DeliveryStatus.SENT ? now.plusSeconds(2) : null, null,
                List.of(new RecipientDTO("student@uportalegre.pt", "TO")),
                Map.of("subject", "Exam Notice"),
                status == DeliveryStatus.SENT ? 1 : 0, 3,
                status == DeliveryStatus.SENT
                        ? List.of(new NotificationAttemptDTO(1, 1, now.plusSeconds(2), DeliveryStatus.SENT, null))
                        : List.of()
        );
    }

    @Test
    void shouldReturn401WhenUnauthenticatedOnAllApiEndpoints() throws Exception {
        mockMvc.perform(post("/api/v1/notifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REQUEST_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.path").value("/api/v1/notifications"));

        mockMvc.perform(get("/api/v1/notifications")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/notifications/10")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/notifications/10/status")).andExpect(status().isUnauthorized());
    }

    @Test
    void shouldReturn401ForInvalidExpiredWrongKeyWrongIssuerAndWrongAudienceTokens() throws Exception {
        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());

        String wrongKeyToken = TestJwtHelper.createSignedToken(
                FOREIGN_KEY, TestJwtHelper.TEST_ISSUER, TestJwtHelper.TEST_AUDIENCE,
                "attacker", "attacker", List.of("notifications:read"), Instant.now().plusSeconds(300));
        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongKeyToken))
                .andExpect(status().isUnauthorized());

        String expiredToken = TestJwtHelper.createSignedToken(
                VALID_KEY, TestJwtHelper.TEST_ISSUER, TestJwtHelper.TEST_AUDIENCE,
                "portal-id", "portal-academico", List.of("notifications:read"), Instant.now().minusSeconds(120));
        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized());

        String wrongIssuerToken = TestJwtHelper.createSignedToken(
                VALID_KEY, "https://evil-idp.example/", TestJwtHelper.TEST_AUDIENCE,
                "portal-id", "portal-academico", List.of("notifications:read"), Instant.now().plusSeconds(300));
        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongIssuerToken))
                .andExpect(status().isUnauthorized());

        String wrongAudienceToken = TestJwtHelper.createSignedToken(
                VALID_KEY, TestJwtHelper.TEST_ISSUER, "https://wrong-api",
                "portal-id", "portal-academico", List.of("notifications:read"), Instant.now().plusSeconds(300));
        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongAudienceToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldAcceptNotificationFromAuthenticatedBiblioteca() throws Exception {
        NotificationDTO created = sampleNotification(10, "biblioteca", DeliveryStatus.CREATED);
        when(notificationService.processApiNotification(any(NotificationDTO.class))).thenReturn(created);

        mockMvc.perform(post("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenForBiblioteca())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REQUEST_BODY))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "/api/v1/notifications/10"))
                .andExpect(jsonPath("$.id").value(10))
                .andExpect(jsonPath("$.sourceApplication").value("biblioteca"));
    }

    @Test
    void shouldRejectInvalidNotificationPayloadWithSpringValidation() throws Exception {
        String invalidBody = """
                { "channelType": "EMAIL", "content": "", "recipients": [] }
                """;

        mockMvc.perform(post("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenForBiblioteca())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid notification request."));
    }

    @Test
    void shouldReturn403WhenBibliotecaAttemptsReadOperations() throws Exception {
        String token = tokenForBiblioteca();

        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value("Application 'biblioteca' is not authorized to perform this operation."));

        mockMvc.perform(get("/api/v1/notifications/15")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/notifications/15/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void shouldAllowPortalAcademicoToQueryStatusResultAndList() throws Exception {
        NotificationDTO dto = sampleNotification(15, "biblioteca", DeliveryStatus.SENT);
        when(notificationService.findByIdForApi(15)).thenReturn(dto);
        when(notificationService.listForApi(null, true)).thenReturn(List.of(dto));

        String token = tokenForPortalAcademico();

        mockMvc.perform(get("/api/v1/notifications/15/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(15))
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.content").doesNotExist());

        mockMvc.perform(get("/api/v1/notifications/15")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(15));

        mockMvc.perform(get("/api/v1/notifications")
                        .param("onlyMine", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(15));

        verify(notificationService).listForApi(null, true);
    }

    @Test
    void shouldReturn404WhenNotificationNotFound() throws Exception {
        when(notificationService.findByIdForApi(999))
                .thenThrow(new NoSuchElementException("Notification not found with ID: 999"));

        String token = tokenForPortalAcademico();

        mockMvc.perform(get("/api/v1/notifications/999/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/notifications/999")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());
    }
}
