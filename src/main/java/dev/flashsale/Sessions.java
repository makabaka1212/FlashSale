package dev.flashsale;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
class Sessions implements HandlerInterceptor {
    private static final Duration TTL = Duration.ofMinutes(30);
    private final StringRedisTemplate redis;
    private final MACSigner signer;
    private final MACVerifier verifier;

    Sessions(StringRedisTemplate redis, @Value("${flash.jwt-secret}") String secret) throws JOSEException {
        this.redis = redis;
        byte[] key = secret.isBlank() ? new SecureRandom().generateSeed(32) : secret.getBytes(StandardCharsets.UTF_8);
        this.signer = new MACSigner(key);
        this.verifier = new MACVerifier(key);
    }

    String create(long user) throws JOSEException {
        String id = UUID.randomUUID().toString();
        redis.opsForValue().set("session:" + id, Long.toString(user), TTL);
        return sign(user, id);
    }

    private String sign(long user, String id) throws JOSEException {
        var claims = new JWTClaimsSet.Builder().subject(Long.toString(user)).jwtID(id)
                .expirationTime(Date.from(Instant.now().plus(TTL))).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        jwt.sign(signer);
        return jwt.serialize();
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) throws JOSEException {
        String header = req.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) return true;
        try {
            SignedJWT jwt = SignedJWT.parse(header.substring(7));
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm()) || !jwt.verify(verifier)) return true;
            var claims = jwt.getJWTClaimsSet();
            Duration left = Duration.between(Instant.now(), claims.getExpirationTime().toInstant());
            if (left.isNegative() || left.isZero()) return true;
            String key = "session:" + claims.getJWTID();
            if (!claims.getSubject().equals(redis.opsForValue().get(key))) return true;
            long user = Long.parseLong(claims.getSubject());
            req.setAttribute("user", user);
            req.setAttribute("sessionKey", key);
            if (left.toMinutes() < 5 && Boolean.TRUE.equals(redis.expire(key, TTL))) {
                res.setHeader("X-Refresh-Token", sign(user, claims.getJWTID()));
            }
        } catch (ParseException | IllegalArgumentException invalid) {
            // The second interceptor enforces authentication on private routes.
        }
        return true;
    }
}
