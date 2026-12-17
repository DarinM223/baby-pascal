package com.d_m.regalloc.linear;

import com.d_m.select.FunctionLoweringInfo;
import com.d_m.select.instr.*;
import com.d_m.select.reg.Register;
import com.d_m.select.reg.RegisterConstraint;
import com.d_m.util.Pair;

import java.util.*;
import java.util.function.Function;

public class BuildIntervals implements RegisterMapping {
    private final InstructionNumbering numbering;
    private final MachineInstruction[] virtualRegisterToMachineInstructionMap;
    private final Register.Virtual[] joinMapping;
    private final Map<Integer, Register.Physical> functionParamToPhysicalMap;
    private final Interval[] intervalMap;

    public BuildIntervals(FunctionLoweringInfo info, InstructionNumbering numbering) {
        this.numbering = numbering;
        this.intervalMap = new Interval[info.numVirtualRegisters()];
        this.virtualRegisterToMachineInstructionMap = new MachineInstruction[info.numVirtualRegisters()];
        this.joinMapping = new Register.Virtual[info.numVirtualRegisters()];
        this.functionParamToPhysicalMap = new HashMap<>();
    }

    public List<Interval> getIntervals() {
        return Arrays.stream(intervalMap).filter(Objects::nonNull).sorted().toList();
    }

    public void runFunction(MachineFunction function) {
        initializeVirtualRegisterMap(function);
        for (MachineBasicBlock block : function.getBlocks()) {
            runBlock(block);
        }
    }

    private void initializeVirtualRegisterMap(MachineFunction function) {
        for (MachineOperand operand : function.getParams()) {
            if (operand instanceof MachineOperand.Register(Register.Virtual(int n, _, RegisterConstraint constraint))) {
                // If the virtual register was a constrained function argument register,
                // then set its instruction to be the first instruction in the entry block of the function.
                virtualRegisterToMachineInstructionMap[n] = function.getBlocks().getFirst().getInstructions().getFirst();
                if (constraint instanceof RegisterConstraint.UsePhysical(Register.Physical register)) {
                    functionParamToPhysicalMap.put(n, register);
                }
            }
        }
        for (MachineBasicBlock block : function.getBlocks()) {
            for (MachineInstruction instruction : block.getInstructions()) {
                for (MachineOperandPair pair : instruction.getOperands()) {
                    if (pair.kind() == MachineOperandKind.DEF &&
                            pair.operand() instanceof MachineOperand.Register(Register.Virtual(int n, _, _))) {
                        virtualRegisterToMachineInstructionMap[n] = instruction;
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
                    if (def instanceof MachineOperand.Register(Register.Virtual(int n, _, _))) {
                        live.clear(n);
                    }
                    if (useAtIndex instanceof MachineOperand.Register(Register.Virtual(int n, _, _))) {
                        live.set(n);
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
                        if (pair.operand() instanceof MachineOperand.Register(Register.Virtual(int n, _, _)) &&
                                !live.get(n)) {
                            live.set(n);
                            MachineInstruction operandInstruction = virtualRegisterToMachineInstructionMap[n];
                            addRange(n, operandInstruction, block, numbering.getInstructionNumber(instruction));
                        }
                    }
                    case DEF -> {
                        switch (pair.operand()) {
                            // Intervals should be created for fixed virtual registers and reused virtual registers, even if they are not used.
                            case MachineOperand.Register(
                                    Register.Virtual(int n, _, RegisterConstraint.UsePhysical(_))
                            ) when !live.get(n) ->
                                    addRange(n, instruction, block, numbering.getInstructionNumber(instruction) + 1);
                            case MachineOperand.Register(
                                    Register.Virtual(int n, _, RegisterConstraint.ReuseOperand(_))
                            ) when !live.get(n) ->
                                    addRange(n, instruction, block, numbering.getInstructionNumber(instruction) + 1);
                            case MachineOperand.Register(Register.Virtual(int n, _, _)) -> {
                                if (!live.get(n)) {
                                    addRange(n, instruction, block, numbering.getInstructionNumber(instruction) + 1);
                                } else {
                                    live.clear(n);
                                }
                            }
                            default -> {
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
        Interval interval = intervalMap[virtualRegister] == null
                ? intervalMap[virtualRegister] = new Interval(1, virtualRegister, fixed != null)
                : intervalMap[virtualRegister];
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
                for (Pair<Register.Virtual, Register.Virtual> pair : instruction.getReuseOperands()) {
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
        Register.Virtual defRegister = null;
        for (MachineOperandPair pair : instruction.getOperands()) {
            if (pair.kind() == MachineOperandKind.DEF &&
                    pair.operand() instanceof MachineOperand.Register(Register.Virtual virtual)) {
                defRegister = virtual;
                break;
            }
        }
        Objects.requireNonNull(defRegister, "Definition register doesn't exist for instruction " + instruction);

        for (MachineOperandPair pair : instruction.getOperands()) {
            if (pair.kind() == MachineOperandKind.USE &&
                    pair.operand() instanceof MachineOperand.Register(Register.Virtual virtual)) {
                join(virtual, defRegister, isPhi);
            }
        }
    }

    /**
     * Get the union-find joined virtual register from a virtual register.
     */
    public Register.Virtual virtualRegisterRep(Register.Virtual reg) {
        Register.Virtual rep = reg;
        while (joinMapping[rep.registerNumber()] != null) {
            rep = joinMapping[rep.registerNumber()];
        }
        // Cache following links so that subsequent calls can be faster.
        if (reg.registerNumber() != rep.registerNumber() &&
                joinMapping[reg.registerNumber()].registerNumber() != rep.registerNumber()) {
            joinMapping[reg.registerNumber()] = rep;
        }
        return rep;
    }

    /**
     * Returns the colored operand from the interval, handling coalescing.
     * Call this after register allocation finishes coloring all the registers.
     * @param reg the virtual register use/def in the instruction
     * @return the colored machine operand (could be a physical register or a stack slot)
     */
    public MachineOperand lookupVirtualRegister(Register.Virtual reg) {
        reg = virtualRegisterRep(reg);
        Interval interval = intervalMap[reg.registerNumber()];
        return interval.getReg();
    }

    /**
     * Rewrites all virtual register operands in every instruction
     * to the colored physical registers or stack slots. Call this after
     * running register allocation.
     */
    public void rewriteColoredRegisters(MachineFunction function) {
        for (MachineBasicBlock block : function.getBlocks()) {
            for (MachineInstruction instruction : block.getInstructions()) {
                for (int i = 0; i < instruction.getOperands().size(); i++) {
                    MachineOperandPair pair = instruction.getOperands().get(i);
                    if (pair.operand() instanceof MachineOperand.Register(Register.Virtual virtual)) {
                        MachineOperand rewritten = lookupVirtualRegister(virtual);
                        instruction.getOperands().set(i, new MachineOperandPair(rewritten, pair.kind()));
                    }
                }
            }
        }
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
    public void join(Register.Virtual value1, Register.Virtual value2, boolean forceJoin) {
        value1 = virtualRegisterRep(value1);
        value2 = virtualRegisterRep(value2);
        if (value1.registerNumber() == value2.registerNumber()) {
            return;
        }
        Interval xInterval = intervalMap[value1.registerNumber()];
        Interval yInterval = intervalMap[value2.registerNumber()];
        Set<Range> i = new HashSet<>(xInterval == null ? List.of() : xInterval.getRanges());
        Set<Range> j = new HashSet<>(yInterval == null ? List.of() : yInterval.getRanges());
        if (xInterval != null && yInterval != null
                && (forceJoin || (!xInterval.overlaps(yInterval)
                && compatible(value1, value2)))) {
            i.addAll(j);
            // Special case where the first value has a constraint but the second value doesn't.
            // We want to preserve the register constraint, since it doesn't overlap.
            boolean xPinned = xInterval.isFixed() || value1.constraint() instanceof RegisterConstraint.UsePhysical(_);
            boolean yPinned = yInterval.isFixed() || value2.constraint() instanceof RegisterConstraint.UsePhysical(_);
            if (xPinned && !yPinned) {
                xInterval.getRanges().clear();
                for (Range range : i) {
                    xInterval.addRange(range);
                }
                joinMapping[value2.registerNumber()] = replaceWithoutConstraint(value2.constraint(), value1);
                intervalMap[value2.registerNumber()] = null;
            } else {
                yInterval.getRanges().clear();
                for (Range range : i) {
                    yInterval.addRange(range);
                }
                joinMapping[value1.registerNumber()] = replaceWithoutConstraint(value1.constraint(), value2);
                intervalMap[value1.registerNumber()] = null;
            }
        }
    }

    private Register.Virtual replaceWithoutConstraint(RegisterConstraint constraint, Register.Virtual replace) {
        return switch (replace) {
            case Register.Virtual(int num, var registerClass, RegisterConstraint.ReuseOperand(_)) ->
                    new Register.Virtual(num, registerClass, constraint);
            default -> replace;
        };
    }

    public boolean compatible(Register.Virtual value1, Register.Virtual value2) {
        Interval xInterval = intervalMap[value1.registerNumber()];
        Interval yInterval = intervalMap[value2.registerNumber()];

        Register.Physical physical1 = null, physical2 = null;
        if (value1.constraint() instanceof RegisterConstraint.UsePhysical(var physical)) {
            physical1 = physical;
        }
        if (value2.constraint() instanceof RegisterConstraint.UsePhysical(var physical)) {
            physical2 = physical;
        }
        // If both are physical, they must be equal to each other. Return early in this case.
        if (physical1 != null && physical2 != null) {
            return physical1.equals(physical2);
        }
        boolean bothAreNotInSpecificRegisters =
                value1.constraint() instanceof RegisterConstraint.Any() &&
                        value2.constraint() instanceof RegisterConstraint.Any();
        boolean oneIsReuseOperand = value1.constraint() instanceof RegisterConstraint.ReuseOperand(_) ||
                value2.constraint() instanceof RegisterConstraint.ReuseOperand(_);
        boolean xSpecificRegisterNoOverlap = physical1 != null && !specificRegisterHasOverlap(physical1, yInterval);
        boolean ySpecificRegisterNoOverlap = physical2 != null && !specificRegisterHasOverlap(physical2, xInterval);
        return bothAreNotInSpecificRegisters || oneIsReuseOperand || xSpecificRegisterNoOverlap || ySpecificRegisterNoOverlap;
    }

    private boolean specificRegisterHasOverlap(Register.Physical physical, Interval noOverlap) {
        if (noOverlap == null) {
            return false;
        }
        MachineOperand operand = new MachineOperand.Register(physical);
        for (Interval interval : intervalMap) {
            if (interval != null && interval.getReg() != null && interval.getReg().equals(operand)) {
                if (noOverlap.overlaps(interval)) {
                    return true;
                }
            }
        }
        return false;
    }

    private Register.Physical getFixedRegisterFromInstruction(int virtualRegister, MachineInstruction instruction) {
        for (MachineOperandPair pair : instruction.getOperands()) {
            if (pair.operand() instanceof MachineOperand.Register(
                    Register.Virtual(int n, _, RegisterConstraint.UsePhysical(var reg))
            ) && n == virtualRegister) {
                return reg;
            }
        }
        return null;
    }
}
