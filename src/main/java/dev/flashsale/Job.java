package dev.flashsale;

import java.util.UUID;

record Job(String offer, long user, String order) {
    static Job parse(String value) {
        String[] parts = value.split(":", -1);
        if (parts.length != 3 || !parts[0].matches("a[0-9a-f]{32}")) {
            throw new IllegalArgumentException("Invalid delivery");
        }
        return new Job(parts[0], Long.parseLong(parts[1]), UUID.fromString(parts[2]).toString());
    }

    String payload() {
        return offer + ":" + user + ":" + order;
    }
}
