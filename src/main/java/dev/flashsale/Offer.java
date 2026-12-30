package dev.flashsale;

import java.util.UUID;

record Offer(String id, String title, int stock, long startsAt, long endsAt) {
    static Offer create(String mode, String title, int stock, long start, long end) {
        String id = (mode.equals("ASYNC") ? "a" : "s") + UUID.randomUUID().toString().replace("-", "");
        return new Offer(id, title, stock, start, end);
    }
}
