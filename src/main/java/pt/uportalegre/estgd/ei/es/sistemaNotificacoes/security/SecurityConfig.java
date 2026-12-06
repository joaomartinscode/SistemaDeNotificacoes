package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    private final ObjectMapper objectMapper;
    private final ClientIdentityProvider clientIdentityProvider;

    @Value("${auth0.issuer-uri}")
    private String issuerUri;

    @Value("${auth0.jwk-set-uri}")
    private String jwkSetUri;

    @Value("${auth0.audience}")
    private String audience;

    @Value("${notification.security.jwks-cache-minutes:30}")
    private long jwksCacheMinutes;

    @Value("${notification.security.jwks-outage-tolerance-hours:24}")
    private long jwksOutageToleranceHours;

    @Value("${notification.security.jwks-warmup-enabled:true}")
    private boolean jwksWarmupEnabled;

    private volatile JWKSource<SecurityContext> jwkSource;

    public SecurityConfig(ObjectMapper objectMapper, ClientIdentityProvider clientIdentityProvider) {
        this.objectMapper = objectMapper;
        this.clientIdentityProvider = clientIdentityProvider;
    }

    @Bean
    @Order(1)
    public SecurityFilterChain apiSecurityFilterChain(
            HttpSecurity http,
            JwtDecoder jwtDecoder,
            JwtAuthenticationConverter jwtAuthenticationConverter) throws Exception {

        AuthenticationEntryPoint unauthorizedHandler = (request, response, authException) -> {
            log.warn("Unauthorized API access to {} {}: {}", request.getMethod(), request.getRequestURI(), authException.getMessage());
            writeJsonError(request, response, HttpStatus.UNAUTHORIZED,
                    "Authentication required or credentials are invalid/expired.");
        };

        AccessDeniedHandler forbiddenHandler = (request, response, accessDeniedException) -> {
            String app = clientIdentityProvider.getCurrentApplicationName().orElse(null);
            String message = app != null
                    ? "Application '" + app + "' is not authorized to perform this operation."
                    : "Client application is not authorized to perform this operation.";
            log.warn("Forbidden API access by app={} on {} {}", app != null ? app : "unknown", request.getMethod(), request.getRequestURI());
            writeJsonError(request, response, HttpStatus.FORBIDDEN, message);
        };

        return http
                .securityMatcher("/api/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(unauthorizedHandler)
                        .accessDeniedHandler(forbiddenHandler))
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint(unauthorizedHandler)
                        .accessDeniedHandler(forbiddenHandler)
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder)
                                .jwtAuthenticationConverter(jwtAuthenticationConverter)))
                .build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain webSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/", "/notifications/**", "/css/**", "/js/**",
                                "/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**", "/error"
                        ).permitAll()
                        .anyRequest().denyAll())
                .build();
    }

    @Bean
    public JwtDecoder jwtDecoder() {
        long cacheTtlMs = TimeUnit.MINUTES.toMillis(Math.max(1, jwksCacheMinutes));
        long refreshAheadMs = TimeUnit.MINUTES.toMillis(Math.max(1, jwksCacheMinutes / 6));
        long outageToleranceMs = TimeUnit.HOURS.toMillis(Math.max(1, jwksOutageToleranceHours));

        try {
            this.jwkSource = JWKSourceBuilder
                    .create(URI.create(jwkSetUri).toURL())
                    .cache(cacheTtlMs, refreshAheadMs)
                    .outageTolerant(outageToleranceMs)
                    .rateLimited(false)
                    .build();
        } catch (MalformedURLException e) {
            throw new IllegalStateException("Invalid auth0.jwk-set-uri: " + jwkSetUri, e);
        }

        return buildJwtDecoder(this.jwkSource, issuerUri, audience);
    }

    public static JwtDecoder buildJwtDecoder(JWKSource<SecurityContext> jwkSource, String issuerUri, String audience) {
        String normalizedIssuer = issuerUri.trim().endsWith("/") ? issuerUri.trim() : issuerUri.trim() + "/";

        DefaultJWTProcessor<SecurityContext> jwtProcessor = new DefaultJWTProcessor<>();
        jwtProcessor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, jwkSource));

        NimbusJwtDecoder decoder = new NimbusJwtDecoder(jwtProcessor);
        OAuth2TokenValidator<Jwt> withIssuer = JwtValidators.createDefaultWithIssuer(normalizedIssuer);
        OAuth2TokenValidator<Jwt> withAudience = new JwtClaimValidator<List<String>>(
                JwtClaimNames.AUD,
                aud -> aud != null && aud.contains(audience)
        );
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(withIssuer, withAudience));
        return decoder;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmUpJwksCache() {
        if (!jwksWarmupEnabled || this.jwkSource == null) {
            return;
        }
        JWKSource<SecurityContext> source = this.jwkSource;
        CompletableFuture.runAsync(() -> {
            try {
                var keys = source.get(new JWKSelector(new JWKMatcher.Builder().build()), null);
                log.info("JWKS cache warm-up loaded {} public key(s) from {}", keys != null ? keys.size() : 0, jwkSetUri);
            } catch (Exception e) {
                log.warn("JWKS cache warm-up failed (will retry on first request): {}", e.getMessage());
            }
        });
    }

    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Set<String> permissions = new LinkedHashSet<>();

            List<String> claimPermissions = jwt.getClaimAsStringList("permissions");
            if (claimPermissions != null) {
                claimPermissions.stream().filter(p -> p != null && !p.isBlank()).forEach(p -> permissions.add(p.trim()));
            }

            if (permissions.isEmpty()) {
                String scope = jwt.getClaimAsString("scope");
                if (scope != null && !scope.isBlank()) {
                    Arrays.stream(scope.split("\\s+")).filter(s -> !s.isBlank()).forEach(permissions::add);
                }
            }

            return permissions.stream()
                    .map(SimpleGrantedAuthority::new)
                    .map(GrantedAuthority.class::cast)
                    .toList();
        });
        return converter;
    }

    private void writeJsonError(
            HttpServletRequest request,
            HttpServletResponse response,
            HttpStatus status,
            String message) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("message", message);
        body.put("path", request.getRequestURI());

        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), body);
    }
}
