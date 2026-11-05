package com.esci.rewrite.model;

import java.util.List;

/**
 * One query with all of its judged products.
 */
public record QueryCase(
        String queryId,
        String query,
        String locale,
        String split,
        List<JudgedProduct> judged
) {
    public QueryCase {
        queryId = queryId == null ? "" : queryId;
        query = query == null ? "" : query;
        locale = locale == null ? "" : locale;
        split = split == null ? "" : split;
        judged = judged == null ? List.of() : List.copyOf(judged);
    }

    public long count(EsciLabel label) {
        return judged.stream().filter(j -> j.label() == label).count();
    }
}
