package pt.uportalegre.estgd.ei.es.sistemaNotificacoes;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.Resource;
import com.nimbusds.jose.util.ResourceRetriever;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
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
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security.ClientIdentityProvider;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security.SecurityConfig;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security.SpringSecurityClientIdentityProvider;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.services.NotificationService;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
        "auth0.audience=https://sistema-notificacoes-api"
})
public class NotificationApiControllerTest {

    private static final String TEST_ISSUER = "https://mock-idp.local/";
    private static final String TEST_AUDIENCE = "https://sistema-notificacoes-api";
    private static final String APP_NAME_CLAIM = "https://sistema-notificacoes/app_name";

    private static final RSAKey VALID_KEY = generateRsaKey("valid-key-1");
    private static final RSAKey FOREIGN_KEY = generateRsaKey("foreign-key-2");
    private static final AtomicBoolean IDP_ONLINE = new AtomicBoolean(true);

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
        JwtDecoder testJwtDecoder() throws Exception {
            String jwksJson = new JWKSet(VALID_KEY.toPublicJWK()).toString();
            ResourceRetriever mockRetriever = url -> {
                if (!IDP_ONLINE.get()) {
                    throw new IOException("Simulated Auth0 JWKS outage");
                }
                return new Resource(jwksJson, "application/json");
            };

            JWKSource<SecurityContext> jwkSource = JWKSourceBuilder
                    .create(URI.create("https://mock-idp.local/.well-known/jwks.json").toURL(), mockRetriever)
                    .cache(TimeUnit.MINUTES.toMillis(30), TimeUnit.MINUTES.toMillis(5))
                    .outageTolerant(TimeUnit.HOURS.toMillis(24))
                    .rateLimited(false)
                    .build();

            return SecurityConfig.buildJwtDecoder(jwkSource, TEST_ISSUER, TEST_AUDIENCE);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ClientIdentityProvider clientIdentityProvider;

    @MockitoBean
    private NotificationService notificationService;

    @BeforeEach
    void resetIdpState() {
        IDP_ONLINE.set(true);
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

        String wrongKeyToken = createSignedToken(
                FOREIGN_KEY, TEST_ISSUER, TEST_AUDIENCE,
                "attacker", "attacker", List.of("notifications:read"), Instant.now().plusSeconds(300));
        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongKeyToken))
                .andExpect(status().isUnauthorized());

        String expiredToken = createSignedToken(
                VALID_KEY, TEST_ISSUER, TEST_AUDIENCE,
                "portal-id", "portal-academico", List.of("notifications:read"), Instant.now().minusSeconds(120));
        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized());

        String wrongIssuerToken = createSignedToken(
                VALID_KEY, "https://evil-idp.example/", TEST_AUDIENCE,
                "portal-id", "portal-academico", List.of("notifications:read"), Instant.now().plusSeconds(300));
        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongIssuerToken))
                .andExpect(status().isUnauthorized());

        String wrongAudienceToken = createSignedToken(
                VALID_KEY, TEST_ISSUER, "https://wrong-api",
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

    @Test
    void shouldIsolateConcurrentRequestsAndRemainResilientWhenIdpIsOffline() throws Exception {
        AtomicInteger idSequence = new AtomicInteger(100);
        when(notificationService.processApiNotification(any(NotificationDTO.class))).thenAnswer(inv -> {
            String currentApp = clientIdentityProvider.getCurrentApplicationName().orElse("unknown");
            return sampleNotification(idSequence.incrementAndGet(), currentApp, DeliveryStatus.CREATED);
        });
        when(notificationService.listForApi(null, false)).thenReturn(List.of());

        String bibliotecaToken = tokenForBiblioteca();
        String portalToken = tokenForPortalAcademico();

        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<String>> tasks = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                boolean isBiblioteca = (i % 2 == 0);
                tasks.add(() -> {
                    if (isBiblioteca) {
                        mockMvc.perform(post("/api/v1/notifications")
                                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bibliotecaToken)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(VALID_REQUEST_BODY))
                                .andExpect(status().isAccepted())
                                .andExpect(jsonPath("$.sourceApplication").value("biblioteca"));

                        mockMvc.perform(get("/api/v1/notifications")
                                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bibliotecaToken))
                                .andExpect(status().isForbidden());
                        return "biblioteca";
                    } else {
                        mockMvc.perform(post("/api/v1/notifications")
                                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + portalToken)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(VALID_REQUEST_BODY))
                                .andExpect(status().isAccepted())
                                .andExpect(jsonPath("$.sourceApplication").value("portal-academico"));

                        mockMvc.perform(get("/api/v1/notifications")
                                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + portalToken))
                                .andExpect(status().isOk());
                        return "portal";
                    }
                });
            }

            int bibliotecaOk = 0;
            int portalOk = 0;
            for (Future<String> future : executor.invokeAll(tasks)) {
                String result = future.get(15, TimeUnit.SECONDS);
                if ("biblioteca".equals(result)) {
                    bibliotecaOk++;
                } else if ("portal".equals(result)) {
                    portalOk++;
                }
            }
            assertEquals(6, bibliotecaOk);
            assertEquals(6, portalOk);
        } finally {
            executor.shutdownNow();
        }

        IDP_ONLINE.set(false);

        mockMvc.perform(post("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bibliotecaToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REQUEST_BODY))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.sourceApplication").value("biblioteca"));

        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + portalToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bibliotecaToken))
                .andExpect(status().isForbidden());

        String expiredToken = createSignedToken(
                VALID_KEY, TEST_ISSUER, TEST_AUDIENCE,
                "portal-id", "portal-academico", List.of("notifications:read"), Instant.now().minusSeconds(120));
        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized());

        String foreignKeyToken = createSignedToken(
                FOREIGN_KEY, TEST_ISSUER, TEST_AUDIENCE,
                "attacker", "attacker", List.of("notifications:read"), Instant.now().plusSeconds(300));
        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + foreignKeyToken))
                .andExpect(status().isUnauthorized());
    }

    private String tokenForBiblioteca() {
        return createSignedToken(
                VALID_KEY, TEST_ISSUER, TEST_AUDIENCE,
                "client-biblioteca-id", "biblioteca",
                List.of("notifications:create"), Instant.now().plusSeconds(300)
        );
    }

    private String tokenForPortalAcademico() {
        return createSignedToken(
                VALID_KEY, TEST_ISSUER, TEST_AUDIENCE,
                "client-portal-id", "portal-academico",
                List.of("notifications:create", "notifications:read"), Instant.now().plusSeconds(300)
        );
    }

    private NotificationDTO sampleNotification(Integer id, String sourceApp, DeliveryStatus status) {
        LocalDateTime now = LocalDateTime.of(2026, 12, 5, 22, 0, 0);
        boolean isSent = (status == DeliveryStatus.SENT);
        LocalDateTime sentAt = null;
        int attempts = 0;
        List<NotificationAttemptDTO> history = List.of();
        if (isSent) {
            sentAt = now.plusSeconds(2);
            attempts = 1;
            history = List.of(new NotificationAttemptDTO(1, 1, sentAt, DeliveryStatus.SENT, null));
        }
        return new NotificationDTO(
                id, sourceApp, "Exam Notice", "Exam starts at 10:00",
                ChannelType.EMAIL, status, Priority.HIGH, now, now, sentAt, null,
                List.of(new RecipientDTO("student@uportalegre.pt", "TO")),
                Map.of("subject", "Exam Notice"),
                attempts, 3, history
        );
    }

    private static RSAKey generateRsaKey(String keyId) {
        try {
            return new RSAKeyGenerator(2048)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .keyID(keyId)
                    .generate();
        } catch (JOSEException e) {
            throw new IllegalStateException("Failed to generate test RSA key", e);
        }
    }

    private static String createSignedToken(
            RSAKey signingKey,
            String issuer,
            String audience,
            String clientId,
            String appName,
            List<String> permissions,
            Instant expiresAt) {
        try {
            Instant now = Instant.now();
            JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                    .issuer(issuer)
                    .audience(audience)
                    .subject(clientId + "@clients")
                    .claim("azp", clientId)
                    .claim("permissions", permissions)
                    .issueTime(Date.from(now.minusSeconds(5)))
                    .expirationTime(Date.from(expiresAt));

            if (appName != null) {
                claims.claim(APP_NAME_CLAIM, appName);
            }

            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .keyID(signingKey.getKeyID())
                    .build();

            SignedJWT signedJWT = new SignedJWT(header, claims.build());
            signedJWT.sign(new RSASSASigner(signingKey));
            return signedJWT.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Failed to sign test JWT", e);
        }
    }
}
