package dev.flashsale;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(properties = "flash.worker=false")
@EnabledIfEnvironmentVariable(named = "FLASH_IT", matches = "1")
class ReplayTest {
    @Autowired OrderBook orders;
    @Autowired Reservations redis;
    @Autowired JdbcTemplate db;

    private Job reserve() {
        String name = UUID.randomUUID().toString().replace("-", "");
        db.update("INSERT INTO account(username,password_hash) VALUES (?,?)", name, "disabled");
        long user = db.queryForObject("SELECT id FROM account WHERE username=?", Long.class, name);
        Offer offer = Offer.create("ASYNC", "Recovery", 2, 0, System.currentTimeMillis() + 60000);
        orders.add(offer);
        redis.prepare(offer);
        Receipt receipt = redis.claim(offer.id(), user);
        return new Job(offer.id(), user, receipt.orderId());
    }

    @Test
    void replayAfterSqlCommitBeforeRedisCallback() throws Exception {
        Job job = reserve();
        Receipt committed = orders.settle(job, false);
        assertThat(redis.pending(job)).isTrue();
        var threads = Executors.newFixedThreadPool(4);
        try {
            var attempts = java.util.stream.IntStream.range(0, 12)
                    .mapToObj(i -> threads.submit(() -> orders.settle(job, i % 2 == 0))).toList();
            for (var attempt : attempts) {
                Receipt duplicate = attempt.get();
                assertThat(duplicate).isEqualTo(committed);
                redis.finish(job, duplicate);
            }
        } finally {
            threads.shutdownNow();
        }
        assertThat(redis.inventory(job.offer())).isEqualTo(new Reservations.Inventory(1, 0));
        assertThat(orders.report(job.offer())).isEqualTo(new OrderBook.Report(2, 1, 1, 1));
    }

    @Test
    void lateDeliveryAfterCancellationCannotConsumeRestoredStock() {
        Job job = reserve();
        Receipt cancelled = orders.settle(job, true);
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        redis.finish(job, cancelled);
        Receipt late = orders.settle(job, false);
        redis.finish(job, late);
        assertThat(late).isEqualTo(cancelled);
        assertThat(redis.inventory(job.offer())).isEqualTo(new Reservations.Inventory(2, 0));
        assertThat(orders.report(job.offer())).isEqualTo(new OrderBook.Report(2, 2, 0, 0));
    }
}
