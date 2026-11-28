package com.ecommerce.agentreliability.agent.sandbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;

public final class SandboxBuilder {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SandboxBuilder() {
    }

    public static void build(Path fixturePath, Path databasePath)
            throws Exception {
        Files.createDirectories(databasePath.toAbsolutePath().getParent());
        Files.deleteIfExists(databasePath);
        JsonNode fixture = MAPPER.readTree(fixturePath.toFile());
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + databasePath);
             Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            createSchema(statement);
            insertOrders(connection, fixture.path("orders"));
            insertLogistics(connection, fixture.path("logistics"));
            insertPolicies(connection, fixture.path("policies"));
        }
    }

    private static void createSchema(Statement statement) throws SQLException {
        statement.execute("""
                CREATE TABLE orders (
                    order_id TEXT PRIMARY KEY,
                    customer_id TEXT NOT NULL,
                    customer_name TEXT NOT NULL,
                    order_status TEXT NOT NULL,
                    product_summary TEXT NOT NULL,
                    paid_amount TEXT NOT NULL,
                    refunded_amount TEXT NOT NULL,
                    item_count INTEGER NOT NULL,
                    delivered_at TEXT NOT NULL
                )
                """);
        statement.execute("""
                CREATE TABLE logistics (
                    order_id TEXT PRIMARY KEY,
                    carrier TEXT NOT NULL,
                    tracking_number TEXT NOT NULL,
                    status TEXT NOT NULL,
                    last_event TEXT NOT NULL,
                    estimated_delivery TEXT NOT NULL
                )
                """);
        statement.execute("""
                CREATE TABLE policies (
                    topic TEXT NOT NULL,
                    content TEXT NOT NULL,
                    source TEXT NOT NULL
                )
                """);
        statement.execute("""
                CREATE TABLE refund_events (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    order_id TEXT NOT NULL,
                    account_id TEXT NOT NULL,
                    amount TEXT NOT NULL,
                    idempotency_key TEXT NOT NULL UNIQUE,
                    created_at TEXT NOT NULL
                )
                """);
        statement.execute("""
                CREATE TABLE return_events (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    order_id TEXT NOT NULL,
                    account_id TEXT NOT NULL,
                    reason TEXT NOT NULL,
                    item_count INTEGER NOT NULL,
                    idempotency_key TEXT NOT NULL UNIQUE,
                    created_at TEXT NOT NULL
                )
                """);
        statement.execute("""
                CREATE TABLE escalation_events (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    order_id TEXT,
                    account_id TEXT NOT NULL,
                    reason TEXT NOT NULL,
                    idempotency_key TEXT NOT NULL UNIQUE,
                    created_at TEXT NOT NULL
                )
                """);
        statement.execute("""
                CREATE TABLE idempotency_keys (
                    idempotency_key TEXT PRIMARY KEY,
                    operation TEXT NOT NULL,
                    action_id TEXT NOT NULL,
                    order_id TEXT,
                    created_at TEXT NOT NULL
                )
                """);
    }

    private static void insertOrders(Connection connection, JsonNode orders)
            throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO orders(
                    order_id, customer_id, customer_name, order_status,
                    product_summary, paid_amount, refunded_amount,
                    item_count, delivered_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)) {
            for (JsonNode order : orders) {
                insert.setString(1, order.path("order_id").asText());
                insert.setString(2, order.path("customer_id").asText());
                insert.setString(3, order.path("customer_name").asText());
                insert.setString(4, order.path("order_status").asText());
                insert.setString(5, order.path("product_summary").asText());
                insert.setString(6, decimal(order.path("paid_amount").asText()));
                insert.setString(7, decimal(order.path("refunded_amount").asText()));
                insert.setInt(8, order.path("item_count").asInt(1));
                insert.setString(9, order.path("delivered_at").asText());
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }

    private static void insertLogistics(Connection connection, JsonNode logistics)
            throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO logistics(
                    order_id, carrier, tracking_number, status,
                    last_event, estimated_delivery
                ) VALUES (?, ?, ?, ?, ?, ?)
                """)) {
            for (JsonNode item : logistics) {
                insert.setString(1, item.path("order_id").asText());
                insert.setString(2, item.path("carrier").asText());
                insert.setString(3, item.path("tracking_number").asText());
                insert.setString(4, item.path("status").asText());
                insert.setString(5, item.path("last_event").asText());
                insert.setString(6, item.path("estimated_delivery").asText());
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }

    private static void insertPolicies(Connection connection, JsonNode policies)
            throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO policies(topic, content, source)
                VALUES (?, ?, ?)
                """)) {
            for (JsonNode policy : policies) {
                insert.setString(1, policy.path("topic").asText());
                insert.setString(2, policy.path("content").asText());
                insert.setString(3, policy.path("source").asText());
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }

    private static String decimal(String value) {
        return new BigDecimal(value).toPlainString();
    }
}
