package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class SpringSecurityClientIdentityProvider implements ClientIdentityProvider {

    private final String appNameClaim;

    public SpringSecurityClientIdentityProvider(
            @Value("${auth0.app-name-claim:https://sistema-notificacoes/app_name}") String appNameClaim) {
        this.appNameClaim = appNameClaim;
    }

    @Override
    public Optional<String> getCurrentApplicationName() {
        Authentication auth = getValidAuthentication();
        if (auth == null) {
            return Optional.empty();
        }

        if (auth.getPrincipal() instanceof Jwt jwt) {
            String customName = jwt.getClaimAsString(appNameClaim);
            if (customName != null && !customName.isBlank()) {
                return Optional.of(customName.trim());
            }
            String azp = jwt.getClaimAsString("azp");
            if (azp != null && !azp.isBlank()) {
                return Optional.of(azp.trim());
            }
            String sub = jwt.getSubject();
            if (sub != null && !sub.isBlank()) {
                return Optional.of(sub.replace("@clients", "").trim());
            }
        }

        return Optional.ofNullable(auth.getName()).filter(name -> !name.isBlank());
    }

    @Override
    public boolean hasPermission(String permission) {
        Authentication auth = getValidAuthentication();
        if (auth == null || permission == null) {
            return false;
        }
        return auth.getAuthorities().stream()
                .anyMatch(authority -> permission.equals(authority.getAuthority()));
    }

    private Authentication getValidAuthentication() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return null;
        }
        return auth;
    }
}
