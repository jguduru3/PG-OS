package in.truerenewables.pgcontrol.config;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Runs database migrations at startup, before JPA validates the schema.
 * Several app instances starting together are safe: Flyway takes a database lock.
 */
@Configuration
public class FlywayConfig {

    @Bean(initMethod = "migrate")
    public Flyway flyway(DataSource dataSource) {
        return Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .cleanDisabled(true)
                .load();
    }

    /** Makes the JPA EntityManagerFactory wait for the "flyway" bean. */
    @Bean
    public static BeanFactoryPostProcessor flywayBeforeJpa() {
        return bf -> {
            for (String name : bf.getBeanNamesForType(jakarta.persistence.EntityManagerFactory.class, true, false)) {
                addDependsOn(bf.getBeanDefinition(name.startsWith("&") ? name.substring(1) : name));
            }
            if (bf.containsBeanDefinition("entityManagerFactory")) addDependsOn(bf.getBeanDefinition("entityManagerFactory"));
        };
    }

    private static void addDependsOn(BeanDefinition def) {
        Set<String> deps = new LinkedHashSet<>();
        if (def.getDependsOn() != null) deps.addAll(Arrays.asList(def.getDependsOn()));
        deps.add("flyway");
        def.setDependsOn(deps.toArray(String[]::new));
    }
}
