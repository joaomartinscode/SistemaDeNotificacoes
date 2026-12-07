package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ClientIdentityProvider clientIdentityProvider;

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

    @Bean
    @Order(1)
    public SecurityFilterChain apiSecurityFilterChain(
            HttpSecurity http,
            JwtDecoder jwtDecoder,
            JwtAuthenticationConverter jwtAuthenticationConverter) {

        return http
                .securityMatcher("/api/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(this::handleUnauthorized)
                        .accessDeniedHandler(this::handleForbidden))
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint(this::handleUnauthorized)
                        .accessDeniedHandler(this::handleForbidden)
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder)
                                .jwtAuthenticationConverter(jwtAuthenticationConverter)))
                .build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain webSecurityFilterChain(HttpSecurity http) {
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
        long cacheMinutes = Math.max(1, jwksCacheMinutes);
        long refreshAheadMinutes = Math.max(1, jwksCacheMinutes / 6);
        long outageHours = Math.max(1, jwksOutageToleranceHours);

        long cacheTtlMs = TimeUnit.MINUTES.toMillis(cacheMinutes);
        long refreshAheadMs = TimeUnit.MINUTES.toMillis(refreshAheadMinutes);
        long outageToleranceMs = TimeUnit.HOURS.toMillis(outageHours);

        try {
            JWKSource<SecurityContext> jwkSource = JWKSourceBuilder
                    .create(URI.create(jwkSetUri).toURL())
                    .cache(cacheTtlMs, refreshAheadMs)
                    .outageTolerant(outageToleranceMs)
                    .rateLimited(false)
                    .build();
            return buildJwtDecoder(jwkSource, issuerUri, audience);
        } catch (MalformedURLException e) {
            throw new IllegalStateException("Invalid auth0.jwk-set-uri: " + jwkSetUri, e);
        }
    }

    public static JwtDecoder buildJwtDecoder(JWKSource<SecurityContext> jwkSource, String issuerUri, String audience) {
        String normalizedIssuer = issuerUri.trim();
        if (!normalizedIssuer.endsWith("/")) {
            normalizedIssuer += "/";
        }

        DefaultJWTProcessor<SecurityContext> jwtProcessor = new DefaultJWTProcessor<>();
        jwtProcessor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, jwkSource));

        NimbusJwtDecoder decoder = new NimbusJwtDecoder(jwtProcessor);
        OAuth2TokenValidator<Jwt> withIssuer = JwtValidators.createDefaultWithIssuer(normalizedIssuer);
        OAuth2TokenValidator<Jwt> withAudience = new JwtClaimValidator<List<String>>(
                JwtClaimNames.AUD,
                aud -> aud.contains(audience)
        );
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(withIssuer, withAudience));
        return decoder;
    }

    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(SecurityConfig::extractAuthorities);
        return converter;
    }

    private static List<GrantedAuthority> extractAuthorities(Jwt jwt) {
        Set<String> permissions = new LinkedHashSet<>();

        List<String> claimPermissions = jwt.getClaimAsStringList("permissions");
        if (claimPermissions != null) {
            for (String permission : claimPermissions) {
                if (permission != null && !permission.isBlank()) {
                    permissions.add(permission.trim());
                }
            }
        }

        if (permissions.isEmpty()) {
            String scope = jwt.getClaimAsString("scope");
            if (scope != null && !scope.isBlank()) {
                String[] scopes = scope.split(" ");
                for (String item : scopes) {
                    String trimmed = item.trim();
                    if (!trimmed.isEmpty()) {
                        permissions.add(trimmed);
                    }
                }
            }
        }

        List<GrantedAuthority> authorities = new ArrayList<>();
        for (String permission : permissions) {
            authorities.add(new SimpleGrantedAuthority(permission));
        }
        return authorities;
    }

    private void handleUnauthorized(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException authException) throws IOException {
        log.warn("Unauthorized API access to {} {}: {}",
                request.getMethod(), request.getRequestURI(), authException.getMessage());
        writeJsonError(request, response, HttpStatus.UNAUTHORIZED,
                "Authentication required or credentials are invalid/expired.");
    }

    private void handleForbidden(
            HttpServletRequest request,
            HttpServletResponse response,
            AccessDeniedException accessDeniedException) throws IOException {
        Optional<String> appOptional = clientIdentityProvider.getCurrentApplicationName();
        String appForLog;
        String message;

        if (appOptional.isPresent()) {
            String app = appOptional.get();
            appForLog = app;
            message = "Application '" + app + "' is not authorized to perform this operation.";
        } else {
            appForLog = "unknown";
            message = "Client application is not authorized to perform this operation.";
        }

        log.warn("Forbidden API access by app={} on {} {}: {}",
                appForLog, request.getMethod(), request.getRequestURI(), accessDeniedException.getMessage());
        writeJsonError(request, response, HttpStatus.FORBIDDEN, message);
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
