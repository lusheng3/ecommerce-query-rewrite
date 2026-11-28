package com.ecommerce.agentreliability.mvp.sandbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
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
            throws IOException, SQLException {
        Files.createDirectories(databasePath.toAbsolutePath().getParent());
        Files.deleteIfExists(databasePath);
        JsonNode fixture = MAPPER.readTree(Files.readAllBytes(fixturePath));
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + databasePath);
             Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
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
                    CREATE TABLE idempotency_keys (
                        idempotency_key TEXT PRIMARY KEY,
                        operation TEXT NOT NULL,
                        order_id TEXT NOT NULL,
                        created_at TEXT NOT NULL
                    )
                    """);

            try (PreparedStatement insert = connection.prepareStatement("""
                    INSERT INTO orders(
                        order_id, customer_id, customer_name, order_status,
                        product_summary, paid_amount, refunded_amount,
                        item_count, delivered_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """)) {
                for (JsonNode order : fixture.path("orders")) {
                    insert.setString(1, order.path("order_id").asText());
                    insert.setString(2, order.path("customer_id").asText());
                    insert.setString(3, order.path("customer_name").asText());
                    insert.setString(4, order.path("order_status").asText());
                    insert.setString(5, order.path("product_summary").asText());
                    insert.setString(6, new BigDecimal(order.path("paid_amount").asText()).toPlainString());
                    insert.setString(7, new BigDecimal(order.path("refunded_amount").asText()).toPlainString());
                    insert.setInt(8, order.path("item_count").asInt(1));
                    insert.setString(9, order.path("delivered_at").asText());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        }
    }
}
