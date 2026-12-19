package com.connect.core.shared.lock;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Serialises operations on an unordered pair of users (friend requests, blocks, opening a direct
 * message) with a transaction-scoped PostgreSQL advisory lock. Both orders of the pair map to the same
 * key, so "A adds B" and "B adds A" running at the same moment cannot both miss each other's request.
 */
@Component
public class PairLocks {

    private final JdbcClient jdbc;

    public PairLocks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Released at commit or rollback. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(String scope, UUID a, UUID b) {
        String key = scope + ":" + low(a, b) + ":" + high(a, b);
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", key)
                .query()
                .singleRow();
    }

    public static UUID low(UUID a, UUID b) {
        return compare(a, b) <= 0 ? a : b;
    }

    public static UUID high(UUID a, UUID b) {
        return compare(a, b) <= 0 ? b : a;
    }

    /**
     * PostgreSQL's uuid order (unsigned, byte by byte). {@link UUID#compareTo} compares signed longs and
     * would disagree for some ids, breaking the {@code user_low < user_high} constraints.
     */
    public static int compare(UUID a, UUID b) {
        int high = Long.compareUnsigned(a.getMostSignificantBits(), b.getMostSignificantBits());
        return high != 0 ? high : Long.compareUnsigned(a.getLeastSignificantBits(), b.getLeastSignificantBits());
    }
}
