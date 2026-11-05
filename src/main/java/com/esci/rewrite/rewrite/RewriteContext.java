package com.esci.rewrite.rewrite;

/**
 * Shared inputs for every rewriter: catalog vocabulary (RAG) and the model
 * gateway (decisions + generation).
 */
public record RewriteContext(CatalogVocabulary vocabulary, com.esci.rewrite.llm.LlmGateway gateway) {
}
