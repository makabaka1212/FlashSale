package dev.flashsale;

import com.fasterxml.jackson.core.JsonProcessingException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class CommunityController {
    private static final String TOP = "{likes}:top";
    private static final DefaultRedisScript<Long> LIKE = new DefaultRedisScript<>("""
            if redis.call('SADD', KEYS[1], ARGV[1]) == 1 then
                redis.call('ZINCRBY', KEYS[2], 1, ARGV[2])
            end
            return tonumber(redis.call('ZSCORE', KEYS[2], ARGV[2]))
            """, Long.class);
    private static final DefaultRedisScript<Long> CHECK_IN = new DefaultRedisScript<>("""
            redis.call('SETBIT', KEYS[1], ARGV[1], 1)
            redis.call('EXPIRE', KEYS[1], 5356800)
            return redis.call('BITCOUNT', KEYS[1])
            """, Long.class);

    private final ShopCatalog catalog;
    private final StringRedisTemplate redis;
    private final JdbcTemplate db;

    CommunityController(ShopCatalog catalog, StringRedisTemplate redis, JdbcTemplate db) {
        this.catalog = catalog;
        this.redis = redis;
        this.db = db;
    }

    @GetMapping("/shops/{id}")
    Shop get(@PathVariable long id) throws JsonProcessingException {
        return catalog.get(id);
    }

    @PostMapping("/shops/{id}/like")
    Map<String, Long> like(@PathVariable long id, @RequestAttribute long user) throws JsonProcessingException {
        catalog.get(id);
        Long count = redis.execute(LIKE, List.of("{likes}:" + id, TOP), Long.toString(user), Long.toString(id));
        return Map.of("likes", count);
    }

    record Ranking(long shopId, long likes) {}

    @GetMapping("/shops/top")
    List<Ranking> top() {
        return redis.opsForZSet().reverseRangeWithScores(TOP, 0, 9).stream()
                .map(t -> new Ranking(Long.parseLong(t.getValue()), t.getScore().longValue())).toList();
    }

    @PostMapping("/check-in")
    Map<String, Long> checkIn(@RequestAttribute long user) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        String key = "checkin:" + user + ":" + YearMonth.from(today);
        return Map.of("daysThisMonth", redis.execute(CHECK_IN, List.of(key), String.valueOf(today.getDayOfMonth()-1)));
    }

    @PostMapping("/follow/{id}")
    void follow(@PathVariable long id, @RequestAttribute long user) {
        if (id == user) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "SELF_FOLLOW");
        if (db.queryForObject("SELECT COUNT(*) FROM account WHERE id=?", Integer.class, id) == 0) {
            throw OrderBook.missing();
        }
        redis.opsForSet().add("following:" + user, Long.toString(id));
    }

    @DeleteMapping("/follow/{id}")
    void unfollow(@PathVariable long id, @RequestAttribute long user) {
        redis.opsForSet().remove("following:" + user, Long.toString(id));
    }

    @GetMapping("/follow")
    List<Long> following(@RequestAttribute long user) {
        return redis.opsForSet().members("following:" + user).stream().map(Long::valueOf).sorted().toList();
    }
}
