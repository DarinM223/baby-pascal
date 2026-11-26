package com.d_m.regalloc.linear;

import com.d_m.select.FunctionLoweringInfo;
import com.d_m.select.instr.*;
import com.d_m.select.reg.Register;
import com.d_m.select.reg.RegisterConstraint;
import com.d_m.select.reg.VirtualRegister;
import com.d_m.util.Pair;

import java.util.*;
import java.util.function.Function;

public class BuildIntervals {
    private record IntervalKey(int instructionNumber, int virtualRegister) {
    }

    private final InstructionNumbering numbering;
    private final MachineInstruction[] virtualRegisterToMachineInstructionMap;
    private final VirtualRegister[] joinMapping;
    private final Map<Integer, Register.Physical> functionParamToPhysicalMap;
    private final Map<IntervalKey, Interval> intervalMap;

    public BuildIntervals(FunctionLoweringInfo info, InstructionNumbering numbering) {
        this.numbering = numbering;
        this.intervalMap = new HashMap<>();
        this.virtualRegisterToMachineInstructionMap = new MachineInstruction[info.numVirtualRegisters()];
        this.joinMapping = new VirtualRegister[info.numVirtualRegisters()];
        this.functionParamToPhysicalMap = new HashMap<>();
    }

    public List<Interval> getIntervals() {
        List<Interval> finalIntervals = new ArrayList<>(intervalMap.values());
        finalIntervals.sort(null);
        return finalIntervals;
    }

    public void runFunction(MachineFunction function) {
        initializeVirtualRegisterMap(function);
        for (MachineBasicBlock block : function.getBlocks()) {
            runBlock(block);
        }
    }

    private void initializeVirtualRegisterMap(MachineFunction function) {
        for (MachineOperand operand : function.getParams()) {
            if (operand instanceof MachineOperand.Register(VirtualRegister reg)) {
                // If the virtual register was a constrained function argument register,
                // then set its instruction to be the first instruction in the entry block of the function.
                virtualRegisterToMachineInstructionMap[reg.registerNumber] = function.getBlocks().getFirst().getInstructions().getFirst();
                if (reg.constraint instanceof RegisterConstraint.UsePhysical(Register.Physical register)) {
                    functionParamToPhysicalMap.put(reg.registerNumber, register);
                }
            }
        }
        for (MachineBasicBlock block : function.getBlocks()) {
            for (MachineInstruction instruction : block.getInstructions()) {
                for (MachineOperandPair pair : instruction.getOperands()) {
                    if (pair.kind() == MachineOperandKind.DEF &&
                            pair.operand() instanceof MachineOperand.Register(VirtualRegister reg)) {
                        virtualRegisterToMachineInstructionMap[reg.registerNumber] = instruction;
                    }
                }
            }
        }
    }

    public void runBlock(MachineBasicBlock block) {
        BitSet live = new BitSet();
        for (MachineBasicBlock successor : block.getSuccessors()) {
            int predecessorIndex = successor.getPredecessors().indexOf(block);
            live.or(successor.getLiveIn());
            for (MachineInstruction instruction : successor.getInstructions()) {
                if (instruction.getInstruction().equals("phi")) {
                    List<MachineOperand> uses = instruction.getOperands().stream()
                            .filter(pair -> pair.kind() == MachineOperandKind.USE)
                            .map(MachineOperandPair::operand)
                            .toList();
                    MachineOperand useAtIndex = uses.get(predecessorIndex);
                    MachineOperand def = instruction.getOperands().stream()
                            .filter(pair -> pair.kind() == MachineOperandKind.DEF)
                            .findFirst()
                            .get()
                            .operand();

                    // live <- live - {phi} union {phi.opd(b)}
                    // Remove the phi's destination, and add the phi's operand
                    // coming from the current block to the successor.
                    if (def instanceof MachineOperand.Register(VirtualRegister reg)) {
                        live.clear(reg.registerNumber);
                    }
                    if (useAtIndex instanceof MachineOperand.Register(VirtualRegister reg)) {
                        live.set(reg.registerNumber);
                    }
                }
            }
        }
        // for each instruction i in live do addRange(i, b, b.last.n+1)
        var it = live.stream().iterator();
        while (it.hasNext()) {
            int virtualRegister = it.next();
            MachineInstruction instruction = virtualRegisterToMachineInstructionMap[virtualRegister];
            if (instruction == null) {
                throw new RuntimeException("Virtual register " + virtualRegister + " doesn't exist in the instructions");
            }
            addRange(virtualRegister, instruction, block, numbering.getInstructionNumber(block.getInstructions().getLast()) + 1);
        }
        for (MachineInstruction instruction : block.getInstructions().reversed()) {
            for (MachineOperandPair pair : instruction.getOperands()) {
                switch (pair.kind()) {
                    case USE -> {
                        if (pair.operand() instanceof MachineOperand.Register(VirtualRegister reg) &&
                                !live.get(reg.registerNumber)) {
                            live.set(reg.registerNumber);
                            MachineInstruction operandInstruction = virtualRegisterToMachineInstructionMap[reg.registerNumber];
                            addRange(reg.registerNumber, operandInstruction, block, numbering.getInstructionNumber(instruction));
                        }
                    }
                    case DEF -> {
                        if (pair.operand() instanceof MachineOperand.Register(VirtualRegister reg)) {
                            switch (reg.constraint) {
                                // Intervals should be created for fixed virtual registers and reused virtual registers, even if they are not used.
                                case RegisterConstraint.UsePhysical(_) when !live.get(reg.registerNumber) ->
                                        addRange(reg.registerNumber, instruction, block, numbering.getInstructionNumber(instruction) + 1);
                                case RegisterConstraint.ReuseOperand(_) when !live.get(reg.registerNumber) ->
                                        addRange(reg.registerNumber, instruction, block, numbering.getInstructionNumber(instruction) + 1);
                                default -> {
                                    if (!live.get(reg.registerNumber)) {
                                        addRange(reg.registerNumber, instruction, block, numbering.getInstructionNumber(instruction) + 1);
                                    } else {
                                        live.clear(reg.registerNumber);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    public void addRange(int virtualRegister, MachineInstruction i, MachineBasicBlock b, int end) {
        int ni = numbering.getInstructionNumber(i);
        int nbf = numbering.getInstructionNumber(b.getInstructions().getFirst());
        int nbl = numbering.getInstructionNumber(b.getInstructions().getLast());
        int start = ni >= nbf && ni <= nbl ? ni : nbf;
        // The numbering for function parameter virtual registers is always the very first instruction,
        // which doesn't contain the register. In that case, use the mapping to find the physical register.
        Register.Physical fixed = functionParamToPhysicalMap.containsKey(virtualRegister)
                ? functionParamToPhysicalMap.get(virtualRegister)
                : getFixedRegisterFromInstruction(virtualRegister, i);

        // Add (start, end) to interval[i.n] merging adjacent ranges
        IntervalKey key = new IntervalKey(ni, virtualRegister);
        Interval interval = intervalMap.computeIfAbsent(key, _ -> new Interval(1, virtualRegister, fixed != null));
        interval.addRange(new Range(start, end));
        if (fixed != null) {
            interval.setReg(new MachineOperand.Register(fixed));
        }
    }

    public void joinIntervalsFunction(MachineFunction function) {
        // First do phis first because they must be joined so that they can be eliminated.
        // Moves don't have to be eliminated.
        for (MachineBasicBlock block : function.getBlocks()) {
            joinIntervalsBlock(block, instruction -> instruction.getInstruction().equals("phi"), true);
        }
        // Next join reuse operands since they must be joined.
        for (MachineBasicBlock block : function.getBlocks()) {
            for (MachineInstruction instruction : block.getInstructions()) {
                for (Pair<VirtualRegister, VirtualRegister> pair : instruction.getReuseOperands()) {
                    join(pair.a(), pair.b(), true);
                }
            }
        }
        for (MachineBasicBlock block : function.getBlocks()) {
            joinIntervalsBlock(block, instruction -> instruction.getInstruction().equals("mov"), false);
        }
    }

    public void joinIntervalsBlock(MachineBasicBlock block, Function<MachineInstruction, Boolean> instructionMatches, boolean isPhi) {
        for (MachineInstruction instruction : block.getInstructions()) {
            if (instructionMatches.apply(instruction)) {
                joinIntervalsInstruction(instruction, isPhi);
            }
        }
    }

    private void joinIntervalsInstruction(MachineInstruction instruction, boolean isPhi) {
        VirtualRegister defRegister = null;
        for (MachineOperandPair pair : instruction.getOperands()) {
            if (pair.kind() == MachineOperandKind.DEF &&
                    pair.operand() instanceof MachineOperand.Register(VirtualRegister virtual)) {
                defRegister = virtual;
                break;
            }
        }
        Objects.requireNonNull(defRegister, "Definition register doesn't exist for instruction " + instruction);

        for (MachineOperandPair pair : instruction.getOperands()) {
            if (pair.kind() == MachineOperandKind.USE &&
                    pair.operand() instanceof MachineOperand.Register(VirtualRegister virtual)) {
                join(virtual, defRegister, isPhi);
            }
        }
    }

    /**
     * Get the union-find joined virtual register from a virtual register.
     */
    public VirtualRegister virtualRegisterRep(VirtualRegister reg) {
        VirtualRegister rep = reg;
        while (joinMapping[rep.registerNumber] != null) {
            rep = joinMapping[rep.registerNumber];
        }
        // Cache following links so that subsequent calls can be faster.
        if (reg.registerNumber != rep.registerNumber &&
                joinMapping[reg.registerNumber].registerNumber != rep.registerNumber) {
            joinMapping[reg.registerNumber] = rep;
        }
        return rep;
    }

    /**
     * Join two virtual registers together so that they use the same physical register.
     * This will currently be called for phi nodes and mov instructions. They shouldn't
     * be called on instructions which have more than one output.
     *
     * @param value1
     * @param value2
     * @param forceJoin if true, then always join the intervals without checking for compatibility.
     *                  This is only for things like phis and reuse operand constraints where it is
     *                  guaranteed that the intervals should be joined.
     */
    public void join(VirtualRegister value1, VirtualRegister value2, boolean forceJoin) {
        MachineInstruction x = virtualRegisterToMachineInstructionMap[value1.registerNumber];
        MachineInstruction y = virtualRegisterToMachineInstructionMap[value2.registerNumber];
        Integer xNumber = numbering.getInstructionNumber(x.rep());
        Integer yNumber = numbering.getInstructionNumber(y.rep());
        VirtualRegister value1Rep = virtualRegisterRep(value1);
        VirtualRegister value2Rep = virtualRegisterRep(value2);
        IntervalKey xKey = new IntervalKey(xNumber, value1Rep.registerNumber);
        IntervalKey yKey = new IntervalKey(yNumber, value2Rep.registerNumber);
        Interval xInterval = intervalMap.get(xKey);
        Interval yInterval = intervalMap.get(yKey);
        Set<Range> i = new HashSet<>(xInterval == null ? List.of() : xInterval.getRanges());
        Set<Range> j = new HashSet<>(yInterval == null ? List.of() : yInterval.getRanges());
        if (xInterval != null && yInterval != null && (forceJoin || (!xInterval.overlaps(yInterval) && compatible(value1, value2)))) {
            i.addAll(j);
            // Special case where the first value has a constraint but the second value doesn't.
            // We want to preserve the register constraint, since it doesn't overlap.
            if (value1.constraint instanceof RegisterConstraint.UsePhysical(_) &&
                    !(value2.constraint instanceof RegisterConstraint.UsePhysical(_))) {
                xInterval.getRanges().clear();
                for (Range range : i) {
                    xInterval.addRange(range);
                }
                joinMapping[value2Rep.registerNumber] = replaceWithoutConstraint(value2.constraint, value1Rep);
                intervalMap.remove(yKey);
            } else {
                yInterval.getRanges().clear();
                for (Range range : i) {
                    yInterval.addRange(range);
                }
                joinMapping[value1Rep.registerNumber] = replaceWithoutConstraint(value1.constraint, value2Rep);
                intervalMap.remove(xKey);
            }
            x.setJoin(y.rep());
        }
    }

    private VirtualRegister replaceWithoutConstraint(RegisterConstraint constraint, VirtualRegister replace) {
        return switch (replace.constraint) {
            case RegisterConstraint.ReuseOperand(_) ->
                    new VirtualRegister(replace.registerNumber, replace.registerClass, constraint);
            default -> replace;
        };
    }

    public boolean compatible(VirtualRegister value1, VirtualRegister value2) {
        boolean bothAreNotInSpecificRegisters =
                value1.constraint instanceof RegisterConstraint.Any() &&
                        value2.constraint instanceof RegisterConstraint.Any();
        boolean bothAreInSameSpecificRegister =
                value1.constraint instanceof RegisterConstraint.UsePhysical(var physical1) &&
                        value2.constraint instanceof RegisterConstraint.UsePhysical(var physical2) &&
                        physical1.equals(physical2);
        boolean oneIsReuseOperand = value1.constraint instanceof RegisterConstraint.ReuseOperand(_) ||
                value2.constraint instanceof RegisterConstraint.ReuseOperand(_);
        MachineInstruction x = virtualRegisterToMachineInstructionMap[value1.registerNumber];
        MachineInstruction y = virtualRegisterToMachineInstructionMap[value2.registerNumber];
        IntervalKey xKey = new IntervalKey(numbering.getInstructionNumber(x), value1.registerNumber);
        IntervalKey yKey = new IntervalKey(numbering.getInstructionNumber(y), value2.registerNumber);
        Interval xInterval = intervalMap.get(xKey);
        Interval yInterval = intervalMap.get(yKey);
        boolean xSpecificRegisterNoOverlap =
                value1.constraint instanceof RegisterConstraint.UsePhysical(var physical) &&
                        !specificRegisterHasOverlap(physical, yInterval);
        boolean ySpecificRegisterNoOverlap =
                value2.constraint instanceof RegisterConstraint.UsePhysical(var physical) &&
                        !specificRegisterHasOverlap(physical, xInterval);
        return bothAreNotInSpecificRegisters || bothAreInSameSpecificRegister || oneIsReuseOperand || xSpecificRegisterNoOverlap || ySpecificRegisterNoOverlap;
    }

    private boolean specificRegisterHasOverlap(Register.Physical physical, Interval noOverlap) {
        if (noOverlap == null) {
            return false;
        }
        MachineOperand operand = new MachineOperand.Register(physical);
        for (Interval interval : intervalMap.values()) {
            if (interval.getReg() != null && interval.getReg().equals(operand)) {
                if (noOverlap.overlaps(interval)) {
                    return true;
                }
            }
        }
        return false;
    }

    private Register.Physical getFixedRegisterFromInstruction(int virtualRegister, MachineInstruction instruction) {
        for (MachineOperandPair pair : instruction.getOperands()) {
            if (pair.operand() instanceof MachineOperand.Register(VirtualRegister reg)
                    && reg.registerNumber == virtualRegister
                    && reg.constraint instanceof RegisterConstraint.UsePhysical(var phys)) {
                return phys;
            }
        }
        return null;
    }
}
