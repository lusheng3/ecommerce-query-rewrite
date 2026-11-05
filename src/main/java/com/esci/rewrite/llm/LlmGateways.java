package com.esci.rewrite.llm;

/**
 * Selects the model backend from environment variables.
 *
 * <p>Default is the offline rule engine so the repository is runnable with no
 * secrets. When a key is present, the remote gateway speaks the same protocol.
 */
public final class LlmGateways {

    private LlmGateways() {
    }

    public static LlmGateway fromEnv() {
        String key = firstNonBlank(
                System.getenv("DASHSCOPE_API_KEY"),
                System.getenv("OPENAI_API_KEY"),
                System.getenv("LLM_API_KEY")
        );
        if (key == null) {
            return new OfflineHeuristicGateway();
        }
        String baseUrl = firstNonBlank(
                System.getenv("LLM_BASE_URL"),
                "https://dashscope.aliyuncs.com/compatible-mode/v1"
        );
        String model = firstNonBlank(System.getenv("LLM_MODEL"), "qwen-plus");
        String jevKey = firstNonBlank(System.getenv("JEV_API_KEY"));
        String jevBase = firstNonBlank(System.getenv("JEV_BASE_URL"), "https://api.typesafe.ai");
        RemoteLlmGateway.Options options = new RemoteLlmGateway.Options(baseUrl, key, model);
        if (jevKey != null) {
            try {
                return options.buildWith(new HttpJevClient(jevBase, jevKey));
            } catch (Exception exception) {
                System.err.println("[warn] Jev client unavailable: " + exception.getMessage());
            }
        }
        return options.build();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }
}
