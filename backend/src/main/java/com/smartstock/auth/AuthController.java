package com.smartstock.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Currency;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final JdbcClient jdbc;
    private final AuthenticationManager authenticationManager;
    private final PasswordEncoder passwordEncoder;
    private final SecurityContextRepository securityContextRepository = new HttpSessionSecurityContextRepository();

    public AuthController(
            JdbcClient jdbc,
            AuthenticationManager authenticationManager,
            PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.authenticationManager = authenticationManager;
        this.passwordEncoder = passwordEncoder;
    }

    @GetMapping("/csrf")
    public CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }

    @PostMapping("/register")
    @Transactional
    public AuthResponse register(
            @Valid @RequestBody RegisterRequest request,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        String timezone;
        try {
            timezone = ZoneId.of(request.timezone().trim()).getId();
        } catch (DateTimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a valid IANA timezone");
        }
        String currency;
        try {
            currency = Currency.getInstance(request.currency().trim().toUpperCase(Locale.ROOT)).getCurrencyCode();
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a valid ISO 4217 currency code");
        }
        if (request.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be at most 72 UTF-8 bytes");
        }

        KeyHolder userKey = new GeneratedKeyHolder();
        try {
            jdbc.sql("""
                            INSERT INTO users (email, password_hash, full_name, phone)
                            VALUES (:email, :password, :name, :phone)
                            """)
                    .param("email", email)
                    .param("password", passwordEncoder.encode(request.password()))
                    .param("name", request.fullName().trim())
                    .param("phone", request.phone() == null || request.phone().isBlank()
                            ? null : request.phone().trim())
                    .update(userKey);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(CONFLICT, "An account with this email already exists");
        }

        Number userKeyValue = userKey.getKey();
        if (userKeyValue == null) {
            throw new IllegalStateException("Could not create user account");
        }
        long userId = userKeyValue.longValue();

        KeyHolder storeKey = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO stores (name, currency_code, timezone)
                        VALUES (:name, :currency, :timezone)
                        """)
                .param("name", request.storeName().trim())
                .param("currency", currency)
                .param("timezone", timezone)
                .update(storeKey);
        Number storeKeyValue = storeKey.getKey();
        if (storeKeyValue == null) {
            throw new IllegalStateException("Could not create store");
        }
        long storeId = storeKeyValue.longValue();
        jdbc.sql("""
                        INSERT INTO store_users (store_id, user_id, role)
                        VALUES (:storeId, :userId, 'OWNER')
                        """)
                .param("storeId", storeId)
                .param("userId", userId)
                .update();
        return authenticate(email, request.password(), servletRequest, servletResponse);
    }

    @PostMapping("/login")
    public AuthResponse login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse) {
        return authenticate(request.email().trim().toLowerCase(Locale.ROOT), request.password(),
                servletRequest, servletResponse);
    }

    @GetMapping("/me")
    public AuthResponse me() {
        StorePrincipal principal = currentPrincipal();
        return response(principal);
    }

    @PostMapping("/logout")
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        SecurityContextHolder.clearContext();
        var session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        response.setStatus(HttpStatus.NO_CONTENT.value());
    }

    private AuthResponse authenticate(
            String email,
            String password,
            HttpServletRequest request,
            HttpServletResponse response) {
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(email, password));
        } catch (org.springframework.security.core.AuthenticationException e) {
            throw new ResponseStatusException(UNAUTHORIZED, "Invalid email or password");
        }

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        if (request.getSession(false) != null) {
            request.changeSessionId();
        }
        securityContextRepository.saveContext(context, request, response);
        StorePrincipal principal = (StorePrincipal) authentication.getPrincipal();
        jdbc.sql("UPDATE users SET last_login_at = UTC_TIMESTAMP() WHERE id = :id")
                .param("id", principal.id())
                .update();
        return response(principal);
    }

    private AuthResponse response(StorePrincipal principal) {
        List<StoreSummary> stores = jdbc.sql("""
                        SELECT s.id, s.name, s.currency_code, su.role
                        FROM store_users su
                        JOIN stores s ON s.id = su.store_id
                        WHERE su.user_id = :userId AND su.is_active = 1 AND s.is_active = 1
                        ORDER BY s.name, s.id
                        """)
                .param("userId", principal.id())
                .query((rs, row) -> new StoreSummary(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("currency_code"),
                        StoreRole.valueOf(rs.getString("role"))))
                .list();
        return new AuthResponse(principal.id(), principal.fullName(), principal.email(), stores);
    }

    private StorePrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof StorePrincipal principal)) {
            throw new ResponseStatusException(UNAUTHORIZED, "Sign in to continue");
        }
        return principal;
    }

    public record RegisterRequest(
            @NotBlank @Size(max = 120) String fullName,
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 12, max = 72) String password,
            @NotBlank @Size(max = 150) String storeName,
            @NotBlank @Size(min = 3, max = 3) String currency,
            @NotBlank @Size(max = 50) String timezone,
            @Size(max = 20) String phone) {
    }

    public record LoginRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 72) String password) {
    }

    public record StoreSummary(long id, String name, String currency, StoreRole role) {
    }

    public record AuthResponse(long userId, String fullName, String email, List<StoreSummary> stores) {
    }

    public record CsrfResponse(String headerName, String token) {
    }
}
