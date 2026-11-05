package com.esci.rewrite.rewrite;

import java.util.List;

/**
 * Input to a rewrite-generation call.
 *
 * @param mode          FREE (M1) or STRUCTURED (M2/M3)
 * @param catalogHints  real catalog vocabulary offered to the model (RAG, M3 only)
 */
public record RewritePrompt(
        String query,
        String locale,
        String defectType,
        Mode mode,
        List<String> catalogHints
) {
    public enum Mode {
        FREE,
        STRUCTURED
    }

    public RewritePrompt {
        query = query == null ? "" : query;
        locale = locale == null ? "" : locale;
        defectType = defectType == null ? "" : defectType;
        mode = mode == null ? Mode.STRUCTURED : mode;
        catalogHints = catalogHints == null ? List.of() : List.copyOf(catalogHints);
    }
}
