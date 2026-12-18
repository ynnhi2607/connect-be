package com.connect.stream;

import com.connect.core.messaging.repository.OutboxRepository;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Leadership of the outbox relay: a PostgreSQL session advisory lock held on a dedicated, pinned
 * connection. If this process dies or its connection drops, PostgreSQL releases the lock and a standby
 * takes over. The same connection LISTENs for outbox notifications, so the leader wakes on every commit
 * instead of polling hard.
 */
final class RelayLeadership implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(RelayLeadership.class);
    /** Arbitrary, stable lock key ("relay" in ASCII). */
    static final long LOCK_KEY = 0x72656C6179L;

    private final Connection connection;

    private RelayLeadership(Connection connection) {
        this.connection = connection;
    }

    /** @return the leadership, or null if another node holds it */
    static RelayLeadership tryAcquire(DataSource dataSource) throws SQLException {
        Connection connection = dataSource.getConnection();
        try {
            connection.setAutoCommit(true);
            boolean acquired;
            try (var statement = connection.prepareStatement("select pg_try_advisory_lock(?)")) {
                statement.setLong(1, LOCK_KEY);
                try (var result = statement.executeQuery()) {
                    acquired = result.next() && result.getBoolean(1);
                }
            }
            if (!acquired) {
                connection.close();
                return null;
            }
            try (Statement statement = connection.createStatement()) {
                statement.execute("listen " + OutboxRepository.NOTIFY_CHANNEL);
            }
            return new RelayLeadership(connection);
        } catch (SQLException | RuntimeException failure) {
            discard(connection);
            throw failure;
        }
    }

    /** Fails if the pinned connection (and with it the lock) is gone. */
    void verify() throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("select 1");
        }
    }

    /**
     * Waits until an outbox notification arrives or {@code timeout} passes. Notifications that arrived
     * while the relay was busy are returned immediately, so no wake-up is lost.
     */
    void awaitWork(Duration timeout) throws SQLException {
        connection.unwrap(PGConnection.class).getNotifications((int) Math.max(1, timeout.toMillis()));
    }

    /** Releases the lock and returns the connection to the pool; discards it if that fails. */
    @Override
    public void close() {
        try (Statement statement = connection.createStatement()) {
            statement.execute("unlisten *");
            statement.execute("select pg_advisory_unlock_all()");
            connection.close();
        } catch (SQLException | RuntimeException failure) {
            log.debug("Could not release relay leadership cleanly; discarding the connection", failure);
            discard(connection);
        }
    }

    /** Aborting makes the pool evict the connection; the server session ends and drops the lock. */
    private static void discard(Connection connection) {
        try {
            connection.abort(Runnable::run);
        } catch (SQLException | RuntimeException ignored) {
            // nothing more we can do
        }
    }
}
