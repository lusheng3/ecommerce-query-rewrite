package com.esci.rewrite.rewrite;

import com.esci.rewrite.model.QueryVariant;

/** M0: no rewrite. The control condition. */
public final class M0Rewriter implements Rewriter {

    @Override
    public String method() {
        return "M0";
    }

    @Override
    public RewriteResult rewrite(QueryVariant variant, RewriteContext context) {
        return new RewriteResult("M0", variant.text(),
                RewriteProposal.identity(variant.text()), "none", 0);
    }
}
