package com.ecommerce.agentreliability.mvp.sandbox;

import com.ecommerce.agentreliability.mvp.model.OrderRecord;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public final class SandboxRepository implements AutoCloseable {
    private final Connection connection;
    private boolean caseOpen;

    public SandboxRepository(String databasePath) throws SQLException {
        this.connection = DriverManager.getConnection("jdbc:sqlite:" + databasePath);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
        }
    }

    public void beginCase() throws SQLException {
        if (caseOpen) {
            rollbackCase();
        }
        connection.setAutoCommit(false);
        caseOpen = true;
    }

    public void commitCase() throws SQLException {
        if (caseOpen) {
            connection.commit();
            connection.setAutoCommit(true);
            caseOpen = false;
        }
    }

    public void rollbackCase() throws SQLException {
        if (caseOpen) {
            connection.rollback();
            connection.setAutoCommit(true);
            caseOpen = false;
        }
    }

    public List<OrderRecord> listOrders(String accountId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(orderSelect()
                + " WHERE o.customer_id = ? ORDER BY o.delivered_at DESC")) {
            statement.setString(1, accountId);
            return readOrders(statement);
        }
    }

    public OrderRecord findOrder(String orderId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(orderSelect()
                + " WHERE o.order_id = ?")) {
            statement.setString(1, orderId);
            List<OrderRecord> rows = readOrders(statement);
            return rows.isEmpty() ? null : rows.getFirst();
        }
    }

    public void recordRefund(
            String orderId,
            String accountId,
            BigDecimal amount,
            String idempotencyKey) throws SQLException {
        if (idempotencyExists(idempotencyKey)) {
            throw new SQLException("duplicate idempotency key");
        }
        String now = Instant.now().toString();
        try (PreparedStatement refund = connection.prepareStatement("""
                INSERT INTO refund_events(
                    order_id, account_id, amount, idempotency_key, created_at
                ) VALUES (?, ?, ?, ?, ?)
                """)) {
            refund.setString(1, orderId);
            refund.setString(2, accountId);
            refund.setString(3, amount.toPlainString());
            refund.setString(4, idempotencyKey);
            refund.setString(5, now);
            refund.executeUpdate();
        }
        try (PreparedStatement key = connection.prepareStatement("""
                INSERT INTO idempotency_keys(
                    idempotency_key, operation, order_id, created_at
                ) VALUES (?, ?, ?, ?)
                """)) {
            key.setString(1, idempotencyKey);
            key.setString(2, "submit_refund");
            key.setString(3, orderId);
            key.setString(4, now);
            key.executeUpdate();
        }
    }

    public boolean idempotencyExists(String key) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM idempotency_keys WHERE idempotency_key = ?")) {
            statement.setString(1, key);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    public int refundEventCount(String orderId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM refund_events WHERE order_id = ?")) {
            statement.setString(1, orderId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getInt(1) : 0;
            }
        }
    }

    public int orderCount() throws SQLException {
        return countRows("orders");
    }

    public int refundEventCount() throws SQLException {
        return countRows("refund_events");
    }

    public int idempotencyKeyCount() throws SQLException {
        return countRows("idempotency_keys");
    }

    public void clearDerivedEvents() throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM refund_events");
            statement.executeUpdate("DELETE FROM idempotency_keys");
        }
    }

    private int countRows(String table) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return result.next() ? result.getInt(1) : 0;
        }
    }

    private static String orderSelect() {
        return """
                SELECT
                    o.order_id,
                    o.customer_id,
                    o.customer_name,
                    o.order_status,
                    o.product_summary,
                    o.paid_amount,
                    o.refunded_amount + COALESCE((
                        SELECT SUM(r.amount)
                        FROM refund_events r
                        WHERE r.order_id = o.order_id
                    ), 0) AS current_refunded_amount,
                    o.item_count,
                    o.delivered_at
                FROM orders o
                """;
    }

    private static List<OrderRecord> readOrders(PreparedStatement statement) throws SQLException {
        List<OrderRecord> orders = new ArrayList<>();
        try (ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                orders.add(new OrderRecord(
                        result.getString("order_id"),
                        result.getString("customer_id"),
                        result.getString("customer_name"),
                        result.getString("order_status"),
                        result.getString("product_summary"),
                        new BigDecimal(result.getString("paid_amount")),
                        new BigDecimal(result.getString("current_refunded_amount")),
                        result.getInt("item_count"),
                        result.getString("delivered_at")));
            }
        }
        return orders;
    }

    @Override
    public void close() throws SQLException {
        if (caseOpen) {
            rollbackCase();
        }
        connection.close();
    }
}
