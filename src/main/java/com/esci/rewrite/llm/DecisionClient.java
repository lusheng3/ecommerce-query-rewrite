package com.esci.rewrite.llm;

/**
 * Pluggable decision backend.
 *
 * <p>The interface is deliberately narrow: state in, typed answers out. The
 * official TypeSafe/Jev endpoint, a constrained chat model, and the offline
 * rule engine all implement the same contract, so experiments do not depend on
 * one vendor being reachable.
 */
public interface DecisionClient extends AutoCloseable {

    String name();

    DecisionResponse decide(DecisionRequest request) throws Exception;

    @Override
    default void close() {
    }
}
