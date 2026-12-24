package com.d_m.pass;

public interface Analysis<Type, T> {
    AnalysisKey<T> getKey();

    T run(Type type, AnalysisManager<Type> manager);
}
