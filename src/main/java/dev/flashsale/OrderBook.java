package dev.flashsale;

import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class OrderBook {
    private final JdbcTemplate db;

    OrderBook(JdbcTemplate db) {
        this.db = db;
    }

    void add(Offer offer) {
        db.update("""
                INSERT INTO offer(id,title,initial_stock,remaining,starts_at,ends_at)
                VALUES (?,?,?,?,?,?)
                """, offer.id(), offer.title(), offer.stock(), offer.stock(), offer.startsAt(), offer.endsAt());
    }

    Optional<Receipt> find(String offer, long user) {
        return db.query("SELECT id,status FROM coupon_order WHERE offer_id=? AND user_id=?",
                (rs, i) -> new Receipt(rs.getString(1), rs.getString(2)), offer, user).stream().findFirst();
    }

    private Offer lockOffer(String id) {
        return db.query("""
                SELECT id,title,initial_stock,starts_at,ends_at FROM offer WHERE id=? FOR UPDATE
                """, (rs, i) -> new Offer(rs.getString(1), rs.getString(2), rs.getInt(3),
                rs.getLong(4), rs.getLong(5)), id).stream().findFirst().orElseThrow(OrderBook::missing);
    }

    @Transactional
    public Receipt buy(String id, long user) {
        Offer offer = lockOffer(id);
        var previous = find(id, user);
        if (previous.isPresent()) return previous.get();
        long now = System.currentTimeMillis();
        if (now < offer.startsAt() || now >= offer.endsAt()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CLOSED");
        }
        if (!decrement(id)) throw new ResponseStatusException(HttpStatus.CONFLICT, "SOLD_OUT");
        return recordOrder(id, user, UUID.randomUUID().toString(), "CONFIRMED");
    }

    // Redeliveries and operator cancellations serialize on the same offer row.
    @Transactional
    public Receipt settle(Job job, boolean cancel) {
        lockOffer(job.offer());
        var previous = find(job.offer(), job.user());
        if (previous.isPresent()) return previous.get();
        String status = cancel ? "CANCELLED" : decrement(job.offer()) ? "CONFIRMED" : "REJECTED";
        return recordOrder(job.offer(), job.user(), job.order(), status);
    }

    private boolean decrement(String id) {
        return db.update("UPDATE offer SET remaining=remaining-1 WHERE id=? AND remaining>0", id) == 1;
    }

    private Receipt recordOrder(String offer, long user, String order, String status) {
        db.update("INSERT INTO coupon_order(id,offer_id,user_id,status) VALUES (?,?,?,?)",
                order, offer, user, status);
        return new Receipt(order, status);
    }

    record Report(int initial, int remaining, long confirmed, long buyers) {}

    Report report(String id) {
        return db.query("""
                SELECT o.initial_stock,o.remaining,COUNT(c.id),COUNT(DISTINCT c.user_id)
                FROM offer o LEFT JOIN coupon_order c ON c.offer_id=o.id AND c.status='CONFIRMED'
                WHERE o.id=? GROUP BY o.id
                """, (r, i) -> new Report(r.getInt(1), r.getInt(2), r.getLong(3), r.getLong(4)), id)
                .stream().findFirst().orElseThrow(OrderBook::missing);
    }

    static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "NOT_FOUND");
    }
}
