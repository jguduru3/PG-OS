package in.truerenewables.pgcontrol.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.List;

@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        @NotBlank String jwtSecret,
        Duration staffTokenTtl,
        Duration tenantTokenTtl,
        @NotBlank String idEncryptionKey,
        @NotBlank String publicBaseUrl,
        @NotBlank String storageDir,
        String timezone,
        List<String> corsOrigins,
        int loginMaxAttempts,
        Duration loginLockDuration,
        /* Shared secret for Cloud Scheduler / cron calls to /internal/jobs/**. Blank = disabled. */
        String jobsToken,
        /* Shared secret for support actions on /internal/admin/**. Blank = disabled. */
        String adminToken
) {
    public AppProperties {
        if (staffTokenTtl == null) staffTokenTtl = Duration.ofHours(12);
        if (tenantTokenTtl == null) tenantTokenTtl = Duration.ofDays(30);
        if (timezone == null) timezone = "Asia/Kolkata";
        if (corsOrigins == null) corsOrigins = List.of();
        if (loginMaxAttempts <= 0) loginMaxAttempts = 5;
        if (loginLockDuration == null) loginLockDuration = Duration.ofMinutes(15);
        if (jobsToken != null && !jobsToken.isBlank() && jobsToken.length() < 24) throw new IllegalStateException("app.jobs-token must be at least 24 characters");
        if (adminToken != null && !adminToken.isBlank() && adminToken.length() < 24) throw new IllegalStateException("app.admin-token must be at least 24 characters");
    }
}
