package com.esci.rewrite.rewrite;

import com.esci.rewrite.model.QueryVariant;

/** M1: free LLM rewrite. No routing, no RAG, no gate. */
public final class M1Rewriter implements Rewriter {

    @Override
    public String method() {
        return "M1";
    }

    @Override
    public RewriteResult rewrite(QueryVariant variant, RewriteContext context) {
        long started = System.nanoTime();
        RewriteProposal proposal;
        try {
            proposal = context.gateway().propose(new RewritePrompt(
                    variant.text(),
                    variant.locale(),
                    variant.defectType(),
                    RewritePrompt.Mode.FREE,
                    java.util.List.of()
            ));
        } catch (Exception exception) {
            proposal = RewriteProposal.identity(variant.text());
        }
        return new RewriteResult("M1", variant.text(), proposal, context.gateway().name(),
                (System.nanoTime() - started) / 1_000_000);
    }
}
