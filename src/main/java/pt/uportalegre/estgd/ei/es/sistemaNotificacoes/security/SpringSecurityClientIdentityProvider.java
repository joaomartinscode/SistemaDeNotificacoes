package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class SpringSecurityClientIdentityProvider implements ClientIdentityProvider {

    @Value("${auth0.app-name-claim:https://sistema-notificacoes/app_name}")
    private String appNameClaim;

    @Override
    public Optional<String> getCurrentApplicationName() {
        Authentication auth = getValidAuthentication();
        if (auth == null) {
            return Optional.empty();
        }

        if (auth.getPrincipal() instanceof Jwt jwt) {
            String appFromJwt = extractApplicationNameFromJwt(jwt);
            if (appFromJwt != null) {
                return Optional.of(appFromJwt);
            }
        }

        String name = auth.getName();
        if (hasText(name)) {
            return Optional.of(name);
        }
        return Optional.empty();
    }

    @Override
    public boolean hasPermission(String permission) {
        Authentication auth = getValidAuthentication();
        if (auth == null || permission == null) {
            return false;
        }
        for (GrantedAuthority authority : auth.getAuthorities()) {
            if (permission.equals(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    private String extractApplicationNameFromJwt(Jwt jwt) {
        String customName = jwt.getClaimAsString(appNameClaim);
        if (hasText(customName)) {
            return customName.trim();
        }

        String azp = jwt.getClaimAsString("azp");
        if (hasText(azp)) {
            return azp.trim();
        }

        String sub = jwt.getSubject();
        if (hasText(sub)) {
            return sub.replace("@clients", "").trim();
        }

        return null;
    }

    private static Authentication getValidAuthentication() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return null;
        }
        return auth;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
