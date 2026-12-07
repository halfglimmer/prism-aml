package com.prism.aml.common;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

@Component
public class GraphWriteLock {

    private final DataSource dataSource;
    private final ReentrantLock localLock = new ReentrantLock();

    public GraphWriteLock(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public <T> T execute(Supplier<T> operation) {
        // Only the local writer pins a connection while waiting for the database session lock.
        if (!localLock.tryLock()) {
            throw busy();
        }
        try (Connection connection = dataSource.getConnection()) {
            if (!acquire(connection)) {
                throw busy();
            }
            try {
                return operation.get();
            } finally {
                release(connection);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("无法管理双库写入锁", exception);
        } finally {
            localLock.unlock();
        }
    }

    private boolean acquire(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT GET_LOCK(CONCAT('prism-graph:', LEFT(SHA2(DATABASE(), 256), 48)), 5)");
             var rows = statement.executeQuery()) {
            return rows.next() && rows.getInt(1) == 1;
        }
    }

    private void release(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT RELEASE_LOCK(CONCAT('prism-graph:', LEFT(SHA2(DATABASE(), 256), 48)))")) {
            statement.execute();
        } catch (SQLException exception) {
            try {
                connection.abort(Runnable::run);
            } catch (SQLException abortError) {
                exception.addSuppressed(abortError);
            }
            throw exception;
        }
    }

    private ResponseStatusException busy() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "正在执行图谱写入，请稍后重试");
    }
}
