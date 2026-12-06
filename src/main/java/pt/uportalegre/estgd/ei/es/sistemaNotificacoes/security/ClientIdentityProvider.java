package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security;

import java.util.Optional;

public interface ClientIdentityProvider {

    Optional<String> getCurrentApplicationName();

    boolean hasPermission(String permission);
}
