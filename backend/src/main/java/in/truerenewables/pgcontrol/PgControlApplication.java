package in.truerenewables.pgcontrol;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

// No default in-memory user: all auth is JWT (staff PIN / tenant magic link).
@SpringBootApplication(excludeName = "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration")
@EnableScheduling
@EnableJpaRepositories(considerNestedRepositories = true)
@ConfigurationPropertiesScan
public class PgControlApplication {
    public static void main(String[] args) {
        SpringApplication.run(PgControlApplication.class, args);
    }
}
