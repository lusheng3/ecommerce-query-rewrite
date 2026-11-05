package com.esci.rewrite.rewrite;

import com.esci.rewrite.model.QueryVariant;

/**
 * A method variant in the ablation (M0-M3).
 */
public interface Rewriter {

    String method();

    RewriteResult rewrite(QueryVariant variant, RewriteContext context);
}
