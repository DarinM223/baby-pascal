package com.d_m.pass;

import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Records a set of analysis keys to be preserved after a pass.
 *
 * @param preserve true if the set of keys is to be preserved and false otherwise
 * @param keys     the set of keys to be preserved or not preserved
 */
public record PreservedAnalyses(boolean preserve, Set<AnalysisKey<?>> keys) {
    public static PreservedAnalyses all() {
        return new PreservedAnalyses(false, Set.of());
    }

    public static PreservedAnalyses none() {
        return new PreservedAnalyses(true, Set.of());
    }

    public PreservedAnalyses add(AnalysisKey<?> key) {
        return new PreservedAnalyses(preserve, this.preserve(preserve, key));
    }

    public PreservedAnalyses remove(AnalysisKey<?> key) {
        return new PreservedAnalyses(preserve, this.preserve(!preserve, key));
    }

    private Set<AnalysisKey<?>> preserve(boolean preserve, AnalysisKey<?> key) {
        if (preserve) {
            return Stream.concat(keys.stream(), Stream.of(key)).collect(Collectors.toUnmodifiableSet());
        } else {
            return keys.stream().filter(k -> !k.equals(key)).collect(Collectors.toUnmodifiableSet());
        }
    }

    public boolean preserves(AnalysisKey<?> key) {
        if (preserve) {
            return keys.contains(key);
        } else {
            return !keys.contains(key);
        }
    }
}
