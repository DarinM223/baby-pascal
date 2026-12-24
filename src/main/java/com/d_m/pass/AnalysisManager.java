package com.d_m.pass;

import java.util.HashMap;
import java.util.Map;

public class AnalysisManager<Type> {
    private final Type type;
    private final Map<AnalysisKey<?>, Object> results;

    public AnalysisManager(Type type) {
        this.type = type;
        this.results = new HashMap<>();
    }

    public Type get() {
        return type;
    }

    @SuppressWarnings("unchecked")
    public <T> T getResult(Analysis<Type, T> analysis) {
        AnalysisKey<T> key = analysis.getKey();
        if (results.containsKey(key)) {
            return (T) results.get(key);
        }
        T result = analysis.run(type, this);
        results.put(key, result);
        return result;
    }

    public void invalidate(PreservedAnalyses preserved) {
        results.keySet().removeIf(k -> !preserved.preserves(k));
    }

    public void invalidateAll() {
        results.clear();
    }
}
