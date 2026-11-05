package com.esci.rewrite.llm;

import com.esci.rewrite.rewrite.RewriteProposal;
import com.esci.rewrite.rewrite.RewritePrompt;

/**
 * A decision backend plus a rewrite generator.
 *
 * <p>Keeping both behind one interface lets the whole experiment run against a
 * remote model or against the deterministic offline engine without any change
 * in the pipeline. Caching is applied at this boundary.
 */
public interface LlmGateway extends AutoCloseable {

    String name();

    DecisionResponse decide(DecisionRequest request) throws Exception;

    RewriteProposal propose(RewritePrompt prompt) throws Exception;

    @Override
    default void close() {
    }
}
