package dev.flashsale;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class Reservations {
    private static final String RETRY = "{flash}:delivery";
    private final DefaultRedisScript<String> reserve = script("reserve", String.class);
    private final DefaultRedisScript<List> lease = script("lease", List.class);
    private final DefaultRedisScript<Long> finish = script("finish", Long.class);
    private final StringRedisTemplate redis;
    private final MeterRegistry meters;

    Reservations(StringRedisTemplate redis, MeterRegistry meters) {
        this.redis = redis;
        this.meters = meters;
        meters.gauge("flash.delivery.pending", this, r -> r.redis.opsForZSet().size(RETRY));
    }

    private static <T> DefaultRedisScript<T> script(String name, Class<T> type) {
        var script = new DefaultRedisScript<T>();
        script.setLocation(new ClassPathResource("lua/" + name + ".lua"));
        script.setResultType(type);
        return script;
    }

    private static String key(String id) {
        return "{flash}:offer:" + id;
    }

    void prepare(Offer offer) {
        redis.opsForHash().putAll(key(offer.id()), java.util.Map.of(
                "available", String.valueOf(offer.stock()), "pending", "0",
                "starts", String.valueOf(offer.startsAt()), "ends", String.valueOf(offer.endsAt())));
    }

    Receipt claim(String id, long user) {
        Job job = new Job(id, user, UUID.randomUUID().toString());
        String value = redis.execute(reserve, List.of(key(id), RETRY),
                Long.toString(user), job.order(), job.payload());
        if ("MISSING".equals(value)) throw OrderBook.missing();
        if ("SOLD_OUT".equals(value) || "CLOSED".equals(value)) {
            meters.counter("flash.claim", "result", value).increment();
            throw new ResponseStatusException(HttpStatus.CONFLICT, value);
        }
        Receipt receipt = decode(value);
        meters.counter("flash.claim", "result",
                receipt.orderId().equals(job.order()) ? "ACCEPTED" : "DUPLICATE").increment();
        return receipt;
    }

    private Receipt decode(String value) {
        String[] parts = value.split(":", 2);
        return new Receipt(parts[1], parts[0]);
    }

    Receipt find(String id, long user) {
        String value = redis.<String, String>opsForHash().get(key(id), Long.toString(user));
        return value == null ? null : decode(value);
    }

    @SuppressWarnings("unchecked")
    List<String> leaseBatch() {
        return redis.execute(lease, List.of(RETRY), "128", "10000");
    }

    boolean pending(Job job) {
        return new Receipt(job.order(), "PENDING").equals(find(job.offer(), job.user()));
    }

    void finish(Job job, Receipt result) {
        if (!job.order().equals(result.orderId())) {
            throw new IllegalStateException("Database and reservation IDs differ");
        }
        Long changed = redis.execute(finish, List.of(key(job.offer()), RETRY),
                Long.toString(job.user()), job.order(), job.payload(), result.status());
        if (Long.valueOf(1).equals(changed)) {
            meters.counter("flash.order", "status", result.status()).increment();
        }
    }

    record Inventory(int available, int pending) {}

    Inventory inventory(String id) {
        var values = redis.<String, String>opsForHash().multiGet(key(id), List.of("available", "pending"));
        if (values.get(0) == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "STATE_MISSING");
        return new Inventory(Integer.parseInt(values.get(0)), Integer.parseInt(values.get(1)));
    }
}
