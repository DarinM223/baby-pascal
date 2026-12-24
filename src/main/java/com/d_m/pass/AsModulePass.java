package com.d_m.pass;

import com.d_m.ssa.Function;
import com.d_m.ssa.Module;
import com.d_m.util.Pair;

public abstract class AsModulePass implements Pass<Function> {
    public Pass<Module> asModulePass(java.util.function.Function<Function, AnalysisManager<Function>> lookup) {
        return (module, _) -> {
            boolean changed = false;
            for (Function function : module.getFunctionList()) {
                AnalysisManager<Function> manager = lookup.apply(function);
                var result = this.run(function, manager);
                changed |= result.a();
                manager.invalidate(result.b());
            }
            return new Pair<>(changed, PreservedAnalyses.all());
        };
    }
}
