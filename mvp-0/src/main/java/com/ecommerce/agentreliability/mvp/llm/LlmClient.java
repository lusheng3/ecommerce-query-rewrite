package com.ecommerce.agentreliability.mvp.llm;

import java.io.IOException;
import java.util.List;

public interface LlmClient {
    LlmResponse chat(List<ChatMessage> messages) throws IOException, InterruptedException;
}
