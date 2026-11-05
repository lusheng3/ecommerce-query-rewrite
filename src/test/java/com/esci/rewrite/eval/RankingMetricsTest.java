package com.esci.rewrite.eval;

import com.esci.rewrite.model.EsciLabel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RankingMetricsTest {

    private final Map<String, EsciLabel> labels = Map.of(
            "e1", EsciLabel.E,
            "e2", EsciLabel.E,
            "s1", EsciLabel.S,
            "c1", EsciLabel.C,
            "i1", EsciLabel.I
    );

    @Test
    void recallAtKCountsAllRelevantGrades() {
        double recall = RankingMetrics.recallAtK(List.of("e1", "s1", "c1", "i1"), labels, 10);
        assertEquals(3.0 / 4.0, recall, 1e-9);
    }

    @Test
    void recallExactUsesOnlyExactGrade() {
        double recall = RankingMetrics.recallExactAtK(List.of("e1", "s1", "c1"), labels, 10);
        assertEquals(0.5, recall, 1e-9);
    }

    @Test
    void ndcgMatchesHandComputedValue() {
        // Gains: E=3, S=2. DCG = 3/log2(2) + 2/log2(3)
        double expectedDcg = 3.0 + 2.0 / (Math.log(3.0) / Math.log(2.0));
        double expectedIdcg = 3.0 + 3.0 / (Math.log(3.0) / Math.log(2.0));
        double ndcg = RankingMetrics.ndcgAtK(List.of("e1", "s1"), labels, 2);
        assertEquals(expectedDcg / expectedIdcg, ndcg, 1e-9);
    }

    @Test
    void mrrReturnsReciprocalRankOfFirstExact() {
        double mrr = RankingMetrics.mrrExact(List.of("s1", "c1", "e1"), labels);
        assertEquals(1.0 / 3.0, mrr, 1e-9);
    }

    @Test
    void unjudgedDistractorsCountAsZeroGain() {
        double recall = RankingMetrics.recallExactAtK(List.of("unknown", "e1"), labels, 10);
        assertEquals(0.5, recall, 1e-9);
    }

    @Test
    void duplicateIdsAreDeduplicatedBeforeScoring() {
        double recall = RankingMetrics.recallExactAtK(List.of("e1", "e1", "s1"), labels, 10);
        assertEquals(0.5, recall, 1e-9);
    }
}
