package pt.uportalegre.estgd.ei.es.clientapp;

import io.github.cdimascio.dotenv.Dotenv;
import io.github.cdimascio.dotenv.DotenvEntry;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

@SpringBootApplication
public class ClientAppApplication {

    public static void main(String[] args) {
        loadEnv();

        if (hasExplicitProfile(args)) {
            SpringApplication.run(ClientAppApplication.class, args);
            return;
        }

        // Default: launch both isolated external client apps simultaneously (:8081 portal + :8082 biblioteca)
        System.setProperty("spring.devtools.restart.enabled", "false");
        new SpringApplicationBuilder(ClientAppApplication.class)
                .profiles("portal")
                .properties("spring.jmx.enabled=false", "spring.devtools.livereload.enabled=false")
                .run(args);

        // IntelliJ injects -Dspring.application.admin.enabled=true; disable it on the 2nd context to avoid JMX collision
        System.setProperty("spring.application.admin.enabled", "false");
        new SpringApplicationBuilder(ClientAppApplication.class)
                .profiles("biblioteca")
                .properties("spring.jmx.enabled=false", "spring.devtools.livereload.enabled=false")
                .run(args);
    }

    private static boolean hasExplicitProfile(String[] args) {
        String prop = System.getProperty("spring.profiles.active");
        String env = System.getenv("SPRING_PROFILES_ACTIVE");
        if ((prop != null && !prop.isBlank()) || (env != null && !env.isBlank())) {
            return true;
        }
        return args != null && Arrays.stream(args).anyMatch(arg -> arg.startsWith("--spring.profiles.active="));
    }

    public static void loadEnv() {
        loadEnvFromDirectory(Path.of("."));
        loadEnvFromDirectory(Path.of("client-app"));
        loadEnvFromDirectory(Path.of(".."));
    }

    private static void loadEnvFromDirectory(Path directory) {
        if (!Files.exists(directory.resolve(".env"))) {
            return;
        }
        Dotenv dotenv = Dotenv.configure()
                .directory(directory.toString())
                .ignoreIfMissing()
                .load();
        for (DotenvEntry entry : dotenv.entries()) {
            if (System.getProperty(entry.getKey()) == null && System.getenv(entry.getKey()) == null) {
                System.setProperty(entry.getKey(), entry.getValue());
            }
        }
    }
}
