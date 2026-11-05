package com.esci.rewrite.rewrite;

import com.esci.rewrite.llm.DecisionResponse;
import com.esci.rewrite.model.QueryVariant;

import java.util.List;

/** Shared flow for M2 and M3: route, then structured rewrite. */
abstract class StructuredRewriter implements Rewriter {

    private final boolean useCatalogHints;

    protected StructuredRewriter(boolean useCatalogHints) {
        this.useCatalogHints = useCatalogHints;
    }

    @Override
    public RewriteResult rewrite(QueryVariant variant, RewriteContext context) {
        long started = System.nanoTime();
        String route = "rewrite";
        String confidenceNote = "";
        try {
            DecisionResponse decision = context.gateway().decide(
                    RewriteStates.request(variant, context.vocabulary()));
            route = decision.answer("route").choice();
            if ("keep".equals(route)) {
                return new RewriteResult(method(), variant.text(),
                        RewriteProposal.identity(variant.text()), context.gateway().name(),
                        (System.nanoTime() - started) / 1_000_000);
            }
            confidenceNote = "route=" + route;
        } catch (Exception exception) {
            confidenceNote = "decision-failed:" + exception.getClass().getSimpleName();
        }

        List<String> hints = List.of();
        String promptQuery = variant.text();
        if (useCatalogHints && context.vocabulary() != null) {
            promptQuery = correctAndTranslate(variant.text(), variant.locale(), context.vocabulary());
            hints = context.vocabulary().hintsFor(promptQuery, 8);
        }

        RewriteProposal proposal;
        try {
            proposal = context.gateway().propose(new RewritePrompt(
                    promptQuery,
                    variant.locale(),
                    variant.defectType(),
                    RewritePrompt.Mode.STRUCTURED,
                    hints
            ));
        } catch (Exception exception) {
            proposal = RewriteProposal.identity(variant.text());
            confidenceNote = confidenceNote + "; propose-failed:" + exception.getClass().getSimpleName();
        }

        String rationale = proposal.rationale();
        if (!confidenceNote.isBlank()) {
            rationale = rationale + " [" + confidenceNote + "]";
        }
        RewriteProposal annotated = new RewriteProposal(
                proposal.coreQuery(),
                proposal.subQueries(),
                proposal.constraints(),
                proposal.negations(),
                proposal.expansions(),
                proposal.confidence(),
                rationale
        );

        return new RewriteResult(method(), variant.text(), annotated,
                context.gateway().name(), (System.nanoTime() - started) / 1_000_000);
    }

    /**
     * RAG correction: repair out-of-vocabulary tokens against the real catalog
     * and translate code-switched tokens into the catalog language.
     */
    private static String correctAndTranslate(String query, String locale, CatalogVocabulary vocabulary) {
        boolean englishCatalog = "us".equalsIgnoreCase(locale) || "code_switch".equalsIgnoreCase(locale);
        List<String> out = new java.util.ArrayList<>();
        for (String token : CatalogVocabulary.splitRaw(query)) {
            String normalized = token;
            if (englishCatalog) {
                String translated = Lexicon.toEnglish(token, "jp");
                if (translated.equals(token)) {
                    translated = Lexicon.toEnglish(token, "es");
                }
                normalized = translated;
            }
            String corrected = vocabulary.correct(normalized);
            out.add(corrected.isBlank() ? normalized : corrected);
        }
        return String.join(" ", out);
    }
}
