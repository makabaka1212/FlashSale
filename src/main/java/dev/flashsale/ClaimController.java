package dev.flashsale;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/offers/{id}")
class ClaimController {
    private final OrderBook orders;

    ClaimController(OrderBook orders) {
        this.orders = orders;
    }

    @PostMapping("/claim")
    ResponseEntity<Receipt> claim(@PathVariable String id, @RequestAttribute long user) {
        return ResponseEntity.ok(orders.buy(id, user));
    }

    @GetMapping("/mine")
    Receipt mine(@PathVariable String id, @RequestAttribute long user) {
        return orders.find(id, user).orElseThrow(OrderBook::missing);
    }
}
