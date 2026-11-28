package in.truerenewables.pgcontrol.security;

import in.truerenewables.pgcontrol.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

@Service
public class JwtService {
    public static final String TYPE_STAFF = "staff";
    public static final String TYPE_TENANT = "tenant";

    private final SecretKey key;
    private final AppProperties props;

    public JwtService(AppProperties props) {
        byte[] secret = props.jwtSecret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalStateException("app.jwt-secret must be at least 32 bytes");
        }
        this.key = Keys.hmacShaKeyFor(secret);
        this.props = props;
    }

    public record Token(String token, Instant expiresAt) {}

    public record Subject(String type, long id, long orgId) {}

    public Token issueStaff(long staffId, long orgId) { return issue(TYPE_STAFF, staffId, orgId, props.staffTokenTtl()); }

    public Token issueTenant(long tenantId, long orgId) { return issue(TYPE_TENANT, tenantId, orgId, props.tenantTokenTtl()); }

    private Token issue(String type, long id, long orgId, Duration ttl) {
        Instant now = Instant.now();
        Instant exp = now.plus(ttl);
        String jwt = Jwts.builder()
                .subject(Long.toString(id))
                .claim("typ", type)
                .claim("org", orgId)
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .signWith(key)
                .compact();
        return new Token(jwt, exp);
    }

    public Optional<Subject> parse(String jwt) {
        try {
            Claims c = Jwts.parser().verifyWith(key).build().parseSignedClaims(jwt).getPayload();
            String type = c.get("typ", String.class);
            Number org = c.get("org", Number.class);
            if (type == null || org == null) return Optional.empty();
            return Optional.of(new Subject(type, Long.parseLong(c.getSubject()), org.longValue()));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
