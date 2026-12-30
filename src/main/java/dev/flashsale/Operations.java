package dev.flashsale;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/ops/offers")
class Operations {
    record Create(@Min(1) @Max(100000) int stock, @NotNull @Pattern(regexp = "SYNC|ASYNC") String mode,
                  @Size(max = 80) String title, Long startsAt, Long endsAt) {}

    private final OrderBook orders;
    private final String token;

    private final Reservations reservations;

    Operations(OrderBook orders, Reservations reservations, @Value("${flash.admin-token}") String token) {
        this.reservations = reservations;
        this.orders = orders;
        this.token = token;
    }

    @ModelAttribute
    void authorize(@RequestHeader(value = "X-Admin-Token", defaultValue = "") String supplied) {
        if (token.isBlank() || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "ADMIN_ONLY");
        }
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Offer create(@Valid @RequestBody Create input) {
        long start = input.startsAt() == null ? System.currentTimeMillis() : input.startsAt();
        long end = input.endsAt() == null ? start + 3600000L : input.endsAt();
        if (start < 0 || end <= start) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_WINDOW");
        var offer = Offer.create(input.mode(), input.title() == null ? "Coffee voucher" : input.title(),
                input.stock(), start, end);
        orders.add(offer);
        if (input.mode().equals("ASYNC")) reservations.prepare(offer);
        return offer;
    }

    @PostMapping("/{id:a[0-9a-f]{32}}/reservations/{user}/{order}/cancel")
    Receipt cancel(@PathVariable String id, @PathVariable long user, @PathVariable String order) {
        Receipt current = reservations.find(id, user);
        if (current == null || !current.orderId().equals(order)) throw OrderBook.missing();
        if (!current.status().equals("PENDING")) return current;
        Job job = new Job(id, user, order);
        Receipt terminal = orders.settle(job, true);
        reservations.finish(job, terminal);
        return terminal;
    }

    record Audit(int initial, int remaining, long confirmed, long buyers, int available, int pending) {}

    @GetMapping("/{id:[as][0-9a-f]{32}}")
    Audit report(@PathVariable String id) {
        var snapshot = orders.report(id);
        var counts = id.startsWith("a") ? reservations.inventory(id)
                : new Reservations.Inventory(snapshot.remaining(), 0);
        return new Audit(snapshot.initial(), snapshot.remaining(), snapshot.confirmed(), snapshot.buyers(),
                counts.available(), counts.pending());
    }
}
