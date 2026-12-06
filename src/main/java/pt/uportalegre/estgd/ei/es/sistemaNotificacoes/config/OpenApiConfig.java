package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI notificationServiceOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("Sistema de Notificacoes API")
                        .version("v1")
                        .description("REST integration contract for external applications to submit notifications, " +
                                "query delivery status, and inspect processing results."));
    }
}
