package com.d_m.pass;

import com.d_m.dom.LengauerTarjan;
import com.d_m.ssa.Block;
import com.d_m.ssa.Function;

public class DominatorsAnalysis implements Analysis<Function, LengauerTarjan<Block>> {
    public static final AnalysisKey<LengauerTarjan<Block>> KEY = new AnalysisKey<>("dominators");
    public static final DominatorsAnalysis INSTANCE = new DominatorsAnalysis();

    public DominatorsAnalysis() {
    }

    @Override
    public AnalysisKey<LengauerTarjan<Block>> getKey() {
        return KEY;
    }

    @Override
    public LengauerTarjan<Block> run(Function function, AnalysisManager<Function> manager) {
        if (function.getBlocks().isEmpty()) {
            return null;
        }
        return new LengauerTarjan<>(function.getBlocks(), function.getBlocks().getFirst());
    }
}
