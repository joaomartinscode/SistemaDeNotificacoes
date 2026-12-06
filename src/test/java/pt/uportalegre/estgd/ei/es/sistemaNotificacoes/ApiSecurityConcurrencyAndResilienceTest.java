package pt.uportalegre.estgd.ei.es.sistemaNotificacoes;

import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.Resource;
import com.nimbusds.jose.util.ResourceRetriever;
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
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dao.NotificationQueueRepository;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dao.NotificationRepository;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.DeliveryChannel;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.factory.DeliveryChannelFactory;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.ChannelType;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Notification;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.NotificationQueueItem;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security.SecurityConfig;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security.SpringSecurityClientIdentityProvider;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.services.NotificationService;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(NotificationApiController.class)
@Import({
        SecurityConfig.class,
        SpringSecurityClientIdentityProvider.class,
        NotificationService.class,
        ApiSecurityConcurrencyAndResilienceTest.OutageTolerantTestConfig.class
})
@TestPropertySource(properties = {
        "auth0.issuer-uri=https://mock-idp.local/",
        "auth0.jwk-set-uri=https://mock-idp.local/.well-known/jwks.json",
        "auth0.audience=https://sistema-notificacoes-api",
        "notification.security.jwks-warmup-enabled=false"
})
public class ApiSecurityConcurrencyAndResilienceTest {

    private static final RSAKey IDP_KEY = TestJwtHelper.generateRsaKey("idp-key-1");
    private static final RSAKey OTHER_KEY = TestJwtHelper.generateRsaKey("other-key-2");
    private static final AtomicBoolean IDP_ONLINE = new AtomicBoolean(true);

    private static final String REQUEST_BODY = """
            {
              "channelType": "EMAIL",
              "priority": "NORMAL",
              "subject": "Concurrent Test",
              "content": "Testing multi-client isolation and JWKS outage resilience",
              "recipients": [
                { "destination": "student@uportalegre.pt", "type": "TO" }
              ]
            }
            """;

    @TestConfiguration
    static class OutageTolerantTestConfig {
        @Bean
        @Primary
        JwtDecoder outageTolerantTestJwtDecoder() throws Exception {
            String jwksJson = TestJwtHelper.toJwksJson(IDP_KEY);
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

            return SecurityConfig.buildJwtDecoder(jwkSource, TestJwtHelper.TEST_ISSUER, TestJwtHelper.TEST_AUDIENCE);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private NotificationRepository notificationRepository;

    @MockitoBean
    private NotificationQueueRepository notificationQueueRepository;

    @MockitoBean
    private DeliveryChannelFactory deliveryChannelFactory;

    private final AtomicInteger idSequence = new AtomicInteger(100);

    @BeforeEach
    void setupMocks() {
        IDP_ONLINE.set(true);
        DeliveryChannel emailChannel = mock(DeliveryChannel.class);
        when(deliveryChannelFactory.getDeliveryChannel(ChannelType.EMAIL)).thenReturn(emailChannel);
        when(notificationRepository.save(any(Notification.class))).thenAnswer(inv -> {
            Notification n = inv.getArgument(0);
            n.setId(idSequence.incrementAndGet());
            return n;
        });
        when(notificationQueueRepository.save(any(NotificationQueueItem.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(notificationRepository.findAllOrderedByCreatedAtDesc()).thenReturn(List.of());
    }

    @Test
    void shouldIsolateConcurrentRequestsAndRemainResilientWhenIdpIsOffline() throws Exception {
        String bibliotecaToken = TestJwtHelper.createSignedToken(
                IDP_KEY, TestJwtHelper.TEST_ISSUER, TestJwtHelper.TEST_AUDIENCE,
                "bib-client-id", "biblioteca", List.of("notifications:create"), Instant.now().plusSeconds(300));
        String portalToken = TestJwtHelper.createSignedToken(
                IDP_KEY, TestJwtHelper.TEST_ISSUER, TestJwtHelper.TEST_AUDIENCE,
                "portal-client-id", "portal-academico",
                List.of("notifications:create", "notifications:read"), Instant.now().plusSeconds(300));

        // 1. Concurrent multi-client requests (validates SecurityContext thread isolation and populates JWKS cache)
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<String>> tasks = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                final boolean isBiblioteca = (i % 2 == 0);
                tasks.add(() -> {
                    if (isBiblioteca) {
                        mockMvc.perform(post("/api/v1/notifications")
                                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bibliotecaToken)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(REQUEST_BODY))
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
                                        .content(REQUEST_BODY))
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
                if ("biblioteca".equals(result)) bibliotecaOk++;
                else if ("portal".equals(result)) portalOk++;
            }
            assertEquals(6, bibliotecaOk);
            assertEquals(6, portalOk);
        } finally {
            executor.shutdownNow();
        }

        // 2. Simulate IdP / JWKS outage
        IDP_ONLINE.set(false);

        // 3. Cached public key continues validating valid tokens and enforcing permissions offline
        mockMvc.perform(post("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bibliotecaToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(REQUEST_BODY))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.sourceApplication").value("biblioteca"));

        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + portalToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bibliotecaToken))
                .andExpect(status().isForbidden());

        // 4. Expired and tampered tokens are STILL rejected with 401 offline
        String expiredToken = TestJwtHelper.createSignedToken(
                IDP_KEY, TestJwtHelper.TEST_ISSUER, TestJwtHelper.TEST_AUDIENCE,
                "portal-client-id", "portal-academico", List.of("notifications:read"), Instant.now().minusSeconds(120));
        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized());

        String foreignKeyToken = TestJwtHelper.createSignedToken(
                OTHER_KEY, TestJwtHelper.TEST_ISSUER, TestJwtHelper.TEST_AUDIENCE,
                "attacker", "attacker", List.of("notifications:read"), Instant.now().plusSeconds(300));
        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + foreignKeyToken))
                .andExpect(status().isUnauthorized());
    }
}
