package com.ecommerce.agentreliability.agent.abcd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class AbcdDatasetReader {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public Dataset read(Path path) throws IOException {
        JsonNode root;
        try (InputStream input = Files.newInputStream(path);
             java.util.zip.GZIPInputStream gzip =
                     new java.util.zip.GZIPInputStream(input)) {
            root = MAPPER.readTree(gzip);
        }
        List<Dialogue> dialogues = new ArrayList<>();
        for (String split : List.of("train", "dev", "test")) {
            JsonNode conversations = root.path(split);
            if (!conversations.isArray()) {
                continue;
            }
            for (JsonNode conversation : conversations) {
                dialogues.add(parseDialogue(split, conversation));
            }
        }
        return new Dataset(path.toAbsolutePath().normalize(), sha256(path), dialogues);
    }

    private static Dialogue parseDialogue(String split, JsonNode conversation) {
        JsonNode scenario = conversation.path("scenario");
        String flow = text(scenario.path("flow"));
        String subflow = text(scenario.path("subflow"));
        JsonNode order = scenario.path("order");
        JsonNode product = scenario.path("product");
        JsonNode personal = scenario.path("personal");
        String orderId = text(order.path("order_id"));
        String customerName = text(personal.path("customer_name"));
        String shippingStatus = text(order.path("shipping_status"));
        String productName = firstText(product.path("names"))
                .orElse("");
        BigDecimal amount = firstDecimal(product.path("amounts"))
                .orElse(null);
        int itemCount = integer(text(order.path("num_products")), 1);
        String accountId = text(personal.path("account_id"));

        List<CustomerTurn> customerTurns = new ArrayList<>();
        JsonNode original = conversation.path("original");
        if (original.isArray()) {
            for (int index = 0; index < original.size(); index++) {
                JsonNode turn = original.get(index);
                if (turn.isArray() && turn.size() >= 2
                        && "customer".equalsIgnoreCase(turn.get(0).asText())) {
                    customerTurns.add(new CustomerTurn(index + 1, turn.get(1).asText()));
                }
            }
        }

        List<ActionTurn> actions = new ArrayList<>();
        JsonNode delexed = conversation.path("delexed");
        if (delexed.isArray()) {
            for (int index = 0; index < delexed.size(); index++) {
                JsonNode turn = delexed.get(index);
                JsonNode targets = turn.path("targets");
                if (!targets.isArray() || targets.size() < 4
                        || targets.get(2).isNull()) {
                    continue;
                }
                actions.add(new ActionTurn(
                        index + 1,
                        targets.get(2).asText(),
                        valueText(targets.get(3))));
            }
        }
        return new Dialogue(
                conversation.path("convo_id").asInt(),
                split,
                flow,
                subflow,
                customerName,
                accountId,
                shippingStatus,
                orderId,
                productName,
                amount,
                itemCount,
                List.copyOf(customerTurns),
                List.copyOf(actions));
    }

    private static Optional<String> firstText(JsonNode node) {
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (!item.asText().isBlank()) {
                    return Optional.of(item.asText());
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<BigDecimal> firstDecimal(JsonNode node) {
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (item.isNumber() || !item.asText().isBlank()) {
                    try {
                        return Optional.of(new BigDecimal(item.asText()));
                    } catch (NumberFormatException ignored) {
                        // Keep looking for a numeric slot.
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static String valueText(JsonNode node) {
        if (node == null || node.isNull()) {
            return "";
        }
        if (node.isArray()) {
            List<String> values = new ArrayList<>();
            node.forEach(item -> values.add(item.asText()));
            return String.join("|", values);
        }
        return node.asText();
    }

    private static String text(JsonNode node) {
        return node == null || node.isMissingNode() || node.isNull()
                ? ""
                : node.asText();
    }

    private static int integer(String text, int fallback) {
        try {
            return text == null || text.isBlank()
                    ? fallback
                    : Integer.parseInt(text);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String sha256(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(path)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public record Dataset(
            Path path,
            String sha256,
            List<Dialogue> dialogues) {

        public Dataset {
            dialogues = List.copyOf(dialogues);
        }

        public Map<Integer, Dialogue> byId() {
            return dialogues.stream().collect(java.util.stream.Collectors.toMap(
                    Dialogue::dialogueId,
                    dialogue -> dialogue,
                    (left, right) -> left,
                    java.util.LinkedHashMap::new));
        }
    }

    public record Dialogue(
            int dialogueId,
            String split,
            String flow,
            String subflow,
            String customerName,
            String accountId,
            String shippingStatus,
            String orderId,
            String product,
            BigDecimal amount,
            int itemCount,
            List<CustomerTurn> customerTurns,
            List<ActionTurn> actions) {

        public Dialogue {
            customerTurns = List.copyOf(customerTurns);
            actions = List.copyOf(actions);
        }
    }

    public record CustomerTurn(int turn, String text) {
    }

    public record ActionTurn(int turn, String action, String values) {
    }
}
