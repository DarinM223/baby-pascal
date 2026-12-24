package com.d_m.pass;

import com.d_m.util.Pair;

public interface Pass<Type> {
    Pair<Boolean, PreservedAnalyses> run(Type type, AnalysisManager<Type> manager);
}
