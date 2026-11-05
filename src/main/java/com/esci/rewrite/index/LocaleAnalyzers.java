package com.esci.rewrite.index;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.cjk.CJKAnalyzer;
import org.apache.lucene.analysis.es.SpanishAnalyzer;
import org.apache.lucene.analysis.ja.JapaneseAnalyzer;
import org.apache.lucene.analysis.standard.StandardAnalyzer;

/**
 * Locale-aware analyzers. BM25 quality depends heavily on tokenization:
 * Japanese needs Kuromoji, Chinese/mixed queries need CJK bigrams, Spanish
 * needs stemming and stop-word handling.
 */
public final class LocaleAnalyzers {

    private LocaleAnalyzers() {
    }

    public static Analyzer forLocale(String locale) {
        String normalized = locale == null ? "" : locale.trim().toLowerCase();
        return switch (normalized) {
            case "es" -> new SpanishAnalyzer();
            case "jp", "ja" -> new JapaneseAnalyzer();
            case "zh", "code_switch", "cs", "mixed" -> new CJKAnalyzer();
            default -> new StandardAnalyzer();
        };
    }
}
