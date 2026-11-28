package in.truerenewables.pgcontrol.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService auth;
    private final LoginRateLimiter limiter;

    public AuthController(AuthService auth, LoginRateLimiter limiter) {
        this.auth = auth;
        this.limiter = limiter;
    }

    public record RegisterRequest(@NotBlank @Size(max = 120) String pgName, @NotBlank @Size(max = 120) String ownerName,
                                  @NotBlank String mobile, @NotBlank String pin,
                                  @Pattern(regexp = "en|te|hi") String language) {}
    public record LoginRequest(@NotBlank String mobile, @NotBlank String pin) {}
    public record InviteAcceptRequest(@NotBlank String token, @NotBlank String pin) {}
    public record TenantLoginRequest(@NotBlank String token) {}

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthService.AuthResult register(@Valid @RequestBody RegisterRequest r, HttpServletRequest req) {
        limiter.check(clientIp(req));
        return auth.registerOwner(r.pgName(), r.ownerName(), r.mobile(), r.pin(), r.language());
    }

    @PostMapping("/login")
    public AuthService.AuthResult login(@Valid @RequestBody LoginRequest r, HttpServletRequest req) {
        limiter.check(clientIp(req));
        return auth.login(r.mobile(), r.pin());
    }

    @PostMapping("/accept-invite")
    public AuthService.AuthResult acceptInvite(@Valid @RequestBody InviteAcceptRequest r, HttpServletRequest req) {
        limiter.check(clientIp(req));
        return auth.acceptInvite(r.token(), r.pin());
    }

    @PostMapping("/tenant")
    public AuthService.AuthResult tenant(@Valid @RequestBody TenantLoginRequest r, HttpServletRequest req) {
        limiter.check(clientIp(req));
        return auth.tenantLogin(r.token());
    }

    /** Behind nginx, server.forward-headers-strategy=native makes getRemoteAddr the real client IP. */
    private static String clientIp(HttpServletRequest req) { return req.getRemoteAddr(); }
}
