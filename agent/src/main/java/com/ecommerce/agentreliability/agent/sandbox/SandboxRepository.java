package com.ecommerce.agentreliability.agent.sandbox;

import com.ecommerce.agentreliability.agent.model.DomainModels.LogisticsRecord;
import com.ecommerce.agentreliability.agent.model.DomainModels.OrderRecord;
import com.ecommerce.agentreliability.agent.model.DomainModels.PolicyRecord;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class SandboxRepository implements AutoCloseable {
    private final Connection connection;
    private boolean requestOpen;

    public SandboxRepository(String databasePath) throws SQLException {
        connection = DriverManager.getConnection("jdbc:sqlite:" + databasePath);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
        }
    }

    public void beginRequest() throws SQLException {
        if (requestOpen) {
            rollbackRequest();
        }
        connection.setAutoCommit(false);
        requestOpen = true;
    }

    public void commitRequest() throws SQLException {
        if (requestOpen) {
            connection.commit();
            connection.setAutoCommit(true);
            requestOpen = false;
        }
    }

    public void rollbackRequest() throws SQLException {
        if (requestOpen) {
            connection.rollback();
            connection.setAutoCommit(true);
            requestOpen = false;
        }
    }

    public Savepoint beginAction(String actionId) throws SQLException {
        String safe = actionId.replaceAll("[^A-Za-z0-9_]", "_");
        return connection.setSavepoint("action_" + safe);
    }

    public void completeAction(Savepoint savepoint) throws SQLException {
        connection.releaseSavepoint(savepoint);
    }

    public void rollbackAction(Savepoint savepoint) throws SQLException {
        connection.rollback(savepoint);
    }

    public List<OrderRecord> listOrders(String accountId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                orderSelect() + " WHERE o.customer_id = ? ORDER BY o.delivered_at DESC")) {
            statement.setString(1, accountId);
            return readOrders(statement);
        }
    }

    public OrderRecord findOrder(String orderId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                orderSelect() + " WHERE o.order_id = ?")) {
            statement.setString(1, orderId);
            List<OrderRecord> orders = readOrders(statement);
            return orders.isEmpty() ? null : orders.getFirst();
        }
    }

    public LogisticsRecord findLogistics(String orderId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT order_id, carrier, tracking_number, status,
                       last_event, estimated_delivery
                FROM logistics
                WHERE order_id = ?
                """)) {
            statement.setString(1, orderId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                return new LogisticsRecord(
                        result.getString("order_id"),
                        result.getString("carrier"),
                        result.getString("tracking_number"),
                        result.getString("status"),
                        result.getString("last_event"),
                        result.getString("estimated_delivery"));
            }
        }
    }

    public List<PolicyRecord> searchPolicies(String topic) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT topic, content, source
                FROM policies
                ORDER BY topic
                """);
             ResultSet result = statement.executeQuery()) {
            String query = topic.toLowerCase(Locale.ROOT).strip();
            Set<String> terms = searchTerms(query);
            List<RankedPolicy> policies = new ArrayList<>();
            while (result.next()) {
                PolicyRecord policy = new PolicyRecord(
                        result.getString("topic"),
                        result.getString("content"),
                        result.getString("source"));
                int score = policyScore(policy, query, terms);
                if (score > 0) {
                    policies.add(new RankedPolicy(policy, score));
                }
            }
            return policies.stream()
                    .sorted(Comparator.comparingInt(RankedPolicy::score)
                            .reversed()
                            .thenComparing(item -> item.policy().topic()))
                    .map(RankedPolicy::policy)
                    .toList();
        }
    }

    public void recordRefund(
            String actionId,
            String orderId,
            String accountId,
            BigDecimal amount,
            String idempotencyKey) throws SQLException {
        requireUnusedKey(idempotencyKey);
        String now = Instant.now().toString();
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO refund_events(
                    order_id, account_id, amount, idempotency_key, created_at
                ) VALUES (?, ?, ?, ?, ?)
                """)) {
            insert.setString(1, orderId);
            insert.setString(2, accountId);
            insert.setString(3, amount.toPlainString());
            insert.setString(4, idempotencyKey);
            insert.setString(5, now);
            insert.executeUpdate();
        }
        recordKey(idempotencyKey, "submit_refund", actionId, orderId, now);
    }

    public void recordReturn(
            String actionId,
            String orderId,
            String accountId,
            String reason,
            int itemCount,
            String idempotencyKey) throws SQLException {
        requireUnusedKey(idempotencyKey);
        String now = Instant.now().toString();
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO return_events(
                    order_id, account_id, reason, item_count,
                    idempotency_key, created_at
                ) VALUES (?, ?, ?, ?, ?, ?)
                """)) {
            insert.setString(1, orderId);
            insert.setString(2, accountId);
            insert.setString(3, reason);
            insert.setInt(4, itemCount);
            insert.setString(5, idempotencyKey);
            insert.setString(6, now);
            insert.executeUpdate();
        }
        recordKey(idempotencyKey, "create_return", actionId, orderId, now);
    }

    public void recordEscalation(
            String actionId,
            String orderId,
            String accountId,
            String reason,
            String idempotencyKey) throws SQLException {
        requireUnusedKey(idempotencyKey);
        String now = Instant.now().toString();
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO escalation_events(
                    order_id, account_id, reason, idempotency_key, created_at
                ) VALUES (?, ?, ?, ?, ?)
                """)) {
            insert.setString(1, orderId);
            insert.setString(2, accountId);
            insert.setString(3, reason);
            insert.setString(4, idempotencyKey);
            insert.setString(5, now);
            insert.executeUpdate();
        }
        recordKey(idempotencyKey, "escalate_to_human", actionId, orderId, now);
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

    public int refundEventCount() throws SQLException {
        return count("refund_events");
    }

    public int refundEventCount(String orderId) throws SQLException {
        return countWhere("refund_events", "order_id", orderId);
    }

    public int returnEventCount() throws SQLException {
        return count("return_events");
    }

    public int escalationEventCount() throws SQLException {
        return count("escalation_events");
    }

    public int idempotencyKeyCount() throws SQLException {
        return count("idempotency_keys");
    }

    public int orderCount() throws SQLException {
        return count("orders");
    }

    private void requireUnusedKey(String key) throws SQLException {
        if (idempotencyExists(key)) {
            throw new SQLException("duplicate idempotency key");
        }
    }

    private void recordKey(
            String key,
            String operation,
            String actionId,
            String orderId,
            String now) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO idempotency_keys(
                    idempotency_key, operation, action_id, order_id, created_at
                ) VALUES (?, ?, ?, ?, ?)
                """)) {
            insert.setString(1, key);
            insert.setString(2, operation);
            insert.setString(3, actionId);
            insert.setString(4, orderId);
            insert.setString(5, now);
            insert.executeUpdate();
        }
    }

    private int count(String table) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return result.next() ? result.getInt(1) : 0;
        }
    }

    private int countWhere(String table, String column, String value)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM " + table + " WHERE " + column + " = ?")) {
            statement.setString(1, value);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getInt(1) : 0;
            }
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

    private static List<OrderRecord> readOrders(PreparedStatement statement)
            throws SQLException {
        try (ResultSet result = statement.executeQuery()) {
            List<OrderRecord> orders = new ArrayList<>();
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
            return orders;
        }
    }

    private static Set<String> searchTerms(String query) {
        Set<String> terms = new LinkedHashSet<>();
        for (String term : query.split("[^\\p{L}\\p{N}]+")) {
            if (!term.isBlank()) {
                terms.add(term);
            }
        }
        return terms;
    }

    private static int policyScore(
            PolicyRecord policy,
            String query,
            Set<String> terms) {
        String topic = policy.topic().toLowerCase(Locale.ROOT);
        String content = policy.content().toLowerCase(Locale.ROOT);
        if (topic.equals(query)) {
            return 100;
        }
        if ((!query.isBlank() && topic.contains(query))
                || (!topic.isBlank() && query.contains(topic))) {
            return 50;
        }
        int score = 0;
        for (String term : terms) {
            if (topic.contains(term)) {
                score += 10;
            } else if (content.contains(term)) {
                score += 3;
            }
        }
        return score;
    }

    private record RankedPolicy(PolicyRecord policy, int score) {
    }

    @Override
    public void close() throws SQLException {
        if (requestOpen) {
            rollbackRequest();
        }
        connection.close();
    }
}
