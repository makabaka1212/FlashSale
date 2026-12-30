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
    record Create(@Min(1) @Max(100000) int stock, @NotNull @Pattern(regexp = "SYNC") String mode,
                  @Size(max = 80) String title, Long startsAt, Long endsAt) {}

    private final OrderBook orders;
    private final String token;

    Operations(OrderBook orders, @Value("${flash.admin-token}") String token) {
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
        var offer = Offer.create(input.title() == null ? "Coffee voucher" : input.title(), input.stock(), start, end);
        orders.add(offer);
        return offer;
    }

    @GetMapping("/{id}")
    OrderBook.Report report(@PathVariable String id) {
        return orders.report(id);
    }
}
