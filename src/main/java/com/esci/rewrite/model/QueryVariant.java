package com.esci.rewrite.model;

import java.util.List;

/**
 * One query variant used in the experiments.
 *
 * <p>A variant carries the query text that is actually searched, plus the ESCI
 * judgments inherited from the source query. Synthetic variants (typos,
 * code-switching) keep the original judgments because the underlying shopping
 * intent is unchanged; the report states this construction explicitly.
 */
public record QueryVariant(
        String variantId,
        String sourceQueryId,
        String text,
        String locale,
        String group,
        String defectType,
        List<JudgedProduct> judged
) {
    public QueryVariant {
        variantId = variantId == null ? "" : variantId;
        sourceQueryId = sourceQueryId == null ? "" : sourceQueryId;
        text = text == null ? "" : text;
        locale = locale == null ? "" : locale;
        group = group == null ? "" : group;
        defectType = defectType == null ? "" : defectType;
        judged = judged == null ? List.of() : List.copyOf(judged);
    }

    public long count(EsciLabel label) {
        return judged.stream().filter(item -> item.label() == label).count();
    }
}
