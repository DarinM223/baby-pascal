package com.d_m.pass;

import com.d_m.ssa.Function;
import com.d_m.ssa.Module;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class PassManager {
    private final List<Pass<Module>> modulePasses;
    private final List<Pass<Function>> functionPasses;
    private final Map<Module, AnalysisManager<Module>> moduleAnalyses;
    private final Map<Function, AnalysisManager<Function>> functionAnalyses;

    public PassManager() {
        modulePasses = new ArrayList<>();
        functionPasses = new ArrayList<>();
        moduleAnalyses = new HashMap<>();
        functionAnalyses = new HashMap<>();
    }

    public AnalysisManager<Module> lookupAnalyses(Module module) {
        return moduleAnalyses.get(module);
    }

    public AnalysisManager<Function> lookupAnalyses(Function function) {
        return functionAnalyses.get(function);
    }

    public PassManager addModulePass(Pass<Module> pass) {
        modulePasses.add(pass);
        return this;
    }

    public PassManager addFunctionPass(Pass<Function> pass) {
        functionPasses.add(pass);
        return this;
    }

    public boolean run(Module module) {
        AnalysisManager<Module> analysisManager = moduleAnalyses.computeIfAbsent(module, AnalysisManager::new);
        boolean changed = false;
        for (Pass<Module> pass : modulePasses) {
            var result = pass.run(module, analysisManager);
            changed |= result.a();
            analysisManager.invalidate(result.b());
        }
        for (Function function : module.getFunctionList()) {
            changed |= run(function);
        }
        return changed;
    }

    public boolean run(Function function) {
        AnalysisManager<Function> analysisManager = functionAnalyses.computeIfAbsent(function, AnalysisManager::new);
        boolean changed = false;
        for (Pass<Function> pass : functionPasses) {
            var result = pass.run(function, analysisManager);
            changed |= result.a();
            analysisManager.invalidate(result.b());
        }
        return changed;
    }

    public void invalidate(Module module, PreservedAnalyses preserved) {
        AnalysisManager<Module> manager = lookupAnalyses(module);
        if (manager != null) {
            manager.invalidate(preserved);
        }
    }

    public void invalidate(Function function, PreservedAnalyses preserved) {
        AnalysisManager<Function> manager = lookupAnalyses(function);
        if (manager != null) {
            manager.invalidate(preserved);
        }
    }

    public void invalidate(PreservedAnalyses preserved) {
        moduleAnalyses.keySet().forEach(module -> invalidate(module, preserved));
        functionAnalyses.keySet().forEach(function -> invalidate(function, preserved));
    }

    public void invalidateAll() {
        functionAnalyses.clear();
        moduleAnalyses.clear();
    }
}
