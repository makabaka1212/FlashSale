package dev.flashsale;

import com.nimbusds.jose.JOSEException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class AuthController {
    record Credentials(@NotBlank @Pattern(regexp = "[a-zA-Z0-9_]{3,32}") String username,
                       @NotBlank @Size(min = 8, max = 64) String password) {}
    record Account(long id, String hash) {}

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final JdbcTemplate db;
    private final Sessions sessions;
    private final StringRedisTemplate redis;

    AuthController(JdbcTemplate db, Sessions sessions, StringRedisTemplate redis) {
        this.db = db;
        this.sessions = sessions;
        this.redis = redis;
    }

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    void register(@Valid @RequestBody Credentials input) {
        validateBytes(input);
        db.update("INSERT INTO account(username,password_hash) VALUES (?,?)",
                input.username(), encoder.encode(input.password()));
    }

    @PostMapping("/auth/login")
    Map<String, Object> login(@Valid @RequestBody Credentials input) throws JOSEException {
        validateBytes(input);
        Account account = db.query("SELECT id,password_hash FROM account WHERE username=?",
                (rs, row) -> new Account(rs.getLong(1), rs.getString(2)), input.username())
                .stream().filter(a -> encoder.matches(input.password(), a.hash())).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "BAD_CREDENTIALS"));
        return Map.of("token", sessions.create(account.id()), "userId", account.id());
    }

    private void validateBytes(Credentials input) {
        if (input.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "PASSWORD_TOO_LONG");
        }
    }

    @GetMapping("/me")
    Map<String, Long> me(@RequestAttribute long user) {
        return Map.of("userId", user);
    }

    @PostMapping("/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@RequestAttribute String sessionKey) {
        redis.delete(sessionKey);
    }
}
