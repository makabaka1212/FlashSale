package dev.flashsale;

import com.rabbitmq.client.Channel;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "flash.worker", matchIfMissing = true)
class DeliveryWorker {
    private static final Logger log = LoggerFactory.getLogger(DeliveryWorker.class);
    private final RabbitTemplate rabbit;
    private final RedissonClient locks;
    private final Reservations reservations;
    private final OrderBook orders;
    private final MeterRegistry meters;

    DeliveryWorker(RabbitTemplate rabbit, RedissonClient locks, Reservations reservations,
                   OrderBook orders, MeterRegistry meters) {
        this.rabbit = rabbit;
        this.locks = locks;
        this.reservations = reservations;
        this.orders = orders;
        this.meters = meters;
    }

    @Scheduled(fixedDelay = 50)
    void publish() {
        for (String payload : reservations.leaseBatch()) {
            var correlation = new CorrelationData();
            correlation.getFuture().whenComplete((confirm, error) -> {
                boolean ok = error == null && confirm.isAck() && correlation.getReturned() == null;
                meters.counter("flash.publish", "result", ok ? "ROUTED" : "RETRY").increment();
            });
            var message = MessageBuilder.withBody(payload.getBytes(StandardCharsets.UTF_8))
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT).build();
            try {
                rabbit.send("", MessagingConfig.ORDERS, message, correlation);
            } catch (RuntimeException unavailable) {
                meters.counter("flash.publish", "result", "RETRY").increment();
                log.warn("Broker unavailable, retry after delivery lease expires: {}", unavailable.getMessage());
                // All jobs in this batch, including the unsent tail, are still on the retry schedule.
                return;
            }
        }
    }

    @RabbitListener(queues = MessagingConfig.ORDERS)
    public void receive(Message message, Channel channel) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();
        try {
            Job job = Job.parse(new String(message.getBody(), StandardCharsets.UTF_8));
            process(job);
        } catch (RuntimeException ex) {
            meters.counter("flash.delivery.dead").increment();
            log.warn("Delivery rejected; outstanding reservations retry independently", ex);
            channel.basicReject(tag, false);
            return;
        }
        channel.basicAck(tag, false);
    }

    private void process(Job job) {
        var lock = locks.getLock("claim:" + job.offer() + ":" + job.user());
        // Another delivery owns the work. The lease covers a crash of that owner.
        if (!lock.tryLock()) return;
        try {
            if (!reservations.pending(job)) return;
            Receipt result = orders.settle(job, false);
            // The transactional service has already committed, so replay is safe from here.
            reservations.finish(job, result);
        } finally {
            if (lock.isHeldByCurrentThread()) lock.unlock();
        }
    }
}
