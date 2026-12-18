package dev.tkkr.moonbase.velocity.storage;

import java.sql.Connection;
import java.sql.SQLException;

/** Use a fresh pooled connection. Publish any cache changes only after this returns. */
@FunctionalInterface
interface MariaDbTransaction<T> {
    T apply(Connection connection) throws SQLException;

    static <T> T run(Connection connection, MariaDbTransaction<T> work) throws SQLException {
        connection.setAutoCommit(false);
        try {
            T result = work.apply(connection);
            connection.commit();
            return result;
        } catch (SQLException | RuntimeException failure) {
            try {
                connection.rollback();
            } catch (SQLException rollback) {
                failure.addSuppressed(rollback);
            }
            throw failure;
        }
    }
}
