package dev.flashsale;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/offers/{id:[as][0-9a-f]{32}}")
class ClaimController {
    private final OrderBook orders;

    private final Reservations reservations;

    ClaimController(OrderBook orders, Reservations reservations) {
        this.orders = orders;
        this.reservations = reservations;
    }

    @PostMapping("/claim")
    ResponseEntity<Receipt> claim(@PathVariable String id, @RequestAttribute long user) {
        if (id.startsWith("s")) return ResponseEntity.ok(orders.buy(id, user));
        Receipt result = reservations.claim(id, user);
        return ResponseEntity.status(result.status().equals("PENDING") ? 202 : 200).body(result);
    }

    @GetMapping("/mine")
    Receipt mine(@PathVariable String id, @RequestAttribute long user) {
        if (id.startsWith("a")) {
            Receipt current = reservations.find(id, user);
            if (current != null) return current;
        }
        return orders.find(id, user).orElseThrow(OrderBook::missing);
    }
}
