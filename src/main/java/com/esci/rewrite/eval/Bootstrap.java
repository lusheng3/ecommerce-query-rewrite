package com.esci.rewrite.eval;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Paired bootstrap confidence intervals.
 *
 * <p>Resampling is over queries, not over documents, because the query is the
 * independent unit. The same resample indices are not shared across methods in
 * this simple implementation; for paired deltas the caller passes the per-query
 * difference vector, which preserves pairing.
 */
public final class Bootstrap {

    private Bootstrap() {
    }

    public record Interval(double mean, double low, double high) {
    }

    public static Interval ci95(List<Double> values, long seed, int iterations) {
        if (values == null || values.isEmpty()) {
            return new Interval(0.0, 0.0, 0.0);
        }
        double mean = values.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        Random random = new Random(seed);
        List<Double> means = new ArrayList<>(iterations);
        int n = values.size();
        for (int iteration = 0; iteration < iterations; iteration++) {
            double sum = 0.0;
            for (int i = 0; i < n; i++) {
                sum += values.get(random.nextInt(n));
            }
            means.add(sum / n);
        }
        means.sort(Double::compareTo);
        int lowIndex = (int) Math.floor(0.025 * iterations);
        int highIndex = (int) Math.min(iterations - 1, Math.ceil(0.975 * iterations));
        return new Interval(mean, means.get(lowIndex), means.get(highIndex));
    }

    public static Interval ci95(List<Double> values, long seed) {
        return ci95(values, seed, 1000);
    }
}
