package dev.flashsale;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.redisson.api.RBloomFilter;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class ShopCatalog {
    record Entry(Shop shop, long refreshAt) {}

    private final Cache<Long, Shop> local = Caffeine.newBuilder()
            .maximumSize(2000).expireAfterWrite(Duration.ofSeconds(5)).build();
    private final ShopMapper shops;
    private final RedissonClient client;
    private final RBloomFilter<Long> ids;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final MeterRegistry meters;

    ShopCatalog(ShopMapper shops, RedissonClient client, StringRedisTemplate redis,
                ObjectMapper json, MeterRegistry meters) {
        this.shops = shops;
        this.client = client;
        this.ids = client.getBloomFilter("shop:ids");
        this.redis = redis;
        this.json = json;
        this.meters = meters;
    }

    @PostConstruct
    void populateFilter() {
        ids.tryInit(100000, 0.01);
        // The demo catalog is read-only. Add IDs here before making new shops visible.
        shops.selectObjs(Wrappers.<Shop>query().select("id")).forEach(id -> ids.add(((Number) id).longValue()));
    }

    Shop get(long id) throws JsonProcessingException {
        Shop cached = local.getIfPresent(id);
        if (cached != null) {
            count("local");
            return cached;
        }
        if (!ids.contains(id)) {
            count("filtered");
            throw OrderBook.missing();
        }
        String key = "shop:data:" + id;
        Entry entry = read(key);
        if (entry != null && entry.refreshAt() > System.currentTimeMillis()) return hit(entry);

        var lock = client.getLock("shop:refresh:" + id);
        try {
            boolean owner = lock.tryLock(entry == null ? 500 : 0, TimeUnit.MILLISECONDS);
            if (!owner) {
                if (entry != null) return hit(entry);
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "RETRY_LATER");
            }
            Entry latest = read(key);
            if (latest != null && latest.refreshAt() > System.currentTimeMillis()) return hit(latest);
            count("database");
            Shop shop = shops.selectById(id);
            if (shop == null) throw OrderBook.missing();
            Entry fresh = new Entry(shop, System.currentTimeMillis() + 60_000);
            redis.opsForValue().set(key, json.writeValueAsString(fresh),
                    Duration.ofSeconds(300 + ThreadLocalRandom.current().nextInt(60)));
            local.put(id, shop);
            return shop;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "INTERRUPTED");
        } finally {
            if (lock.isHeldByCurrentThread()) lock.unlock();
        }
    }

    private Entry read(String key) throws JsonProcessingException {
        String value = redis.opsForValue().get(key);
        return value == null ? null : json.readValue(value, Entry.class);
    }

    private Shop hit(Entry entry) {
        count("redis");
        local.put(entry.shop().id(), entry.shop());
        return entry.shop();
    }

    private void count(String source) {
        meters.counter("flash.shop.lookup", "source", source).increment();
    }
}
