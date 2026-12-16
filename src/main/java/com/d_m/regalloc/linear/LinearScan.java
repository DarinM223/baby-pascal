package com.d_m.regalloc.linear;

import com.d_m.select.FunctionLoweringInfo;
import com.d_m.select.instr.*;
import com.d_m.select.reg.Register;
import com.google.common.collect.Iterables;

import java.util.*;

public class LinearScan {
    private final FunctionLoweringInfo info;
    private final Set<Interval> active;
    private final Set<Interval> inactive;
    private final Set<Interval> handled;

    public LinearScan(FunctionLoweringInfo info) {
        this.info = info;
        active = new HashSet<>();
        inactive = new HashSet<>();
        handled = new HashSet<>();
    }

    public Set<Interval> getHandled() {
        return handled;
    }

    /**
     * Assigns physical registers to the intervals.
     *
     * @param free      set of free physical registers
     * @param intervals list of intervals sorted by the start position
     */
    public void scan(Set<Register.Physical> free, List<Interval> intervals) {
        TreeSet<Interval> unhandled = new TreeSet<>(intervals);
        while (!unhandled.isEmpty()) {
            Interval current = unhandled.removeFirst();

            // Check for active intervals that have expired.
            var it = active.iterator();
            while (it.hasNext()) {
                Interval interval = it.next();
                if (interval.getEnd() < current.getStart()) {
                    it.remove();
                    handled.add(interval);
                    if (interval.getReg() instanceof MachineOperand.Register(Register.Physical physical)) {
                        free.add(physical);
                    }
                } else if (!interval.overlaps(current.getStart())) {
                    it.remove();
                    inactive.add(interval);
                    if (interval.getReg() instanceof MachineOperand.Register(Register.Physical physical)) {
                        free.add(physical);
                    }
                }
            }

            // Check for inactive intervals that expired or become reactivated:
            it = inactive.iterator();
            while (it.hasNext()) {
                Interval interval = it.next();
                if (interval.getEnd() < current.getStart()) {
                    it.remove();
                    handled.add(interval);
                } else if (interval.overlaps(current.getStart())) {
                    it.remove();
                    active.add(interval);
                    if (interval.getReg() instanceof MachineOperand.Register(Register.Physical physical)) {
                        free.remove(physical);
                    }
                }
            }

            // Collect available registers in f:
            SortedSet<Register.Physical> f = new TreeSet<>(free);
            for (Interval interval : inactive) {
                if (interval.overlaps(current) &&
                        interval.getReg() instanceof MachineOperand.Register(Register.Physical physical)) {
                    f.remove(physical);
                }
            }
            for (Interval interval : unhandled) {
                if (interval.isFixed() &&
                        interval.overlaps(current) &&
                        interval.getReg() instanceof MachineOperand.Register(Register.Physical physical)) {
                    f.remove(physical);
                }
            }

            // Select a register from f:
            if (!f.isEmpty()) {
                Register.Physical physical = switch (current.getReg()) {
                    case MachineOperand.Register(Register.Physical reg) -> reg;
                    case null, default -> {
                        Register.Physical taken = f.stream().findFirst().get();
                        current.setReg(new MachineOperand.Register(taken));
                        yield taken;
                    }
                };
                free.remove(physical);
                active.add(current);
            } else {
                assignMemoryLocation(unhandled, current);
            }
        }
    }

    private void assignMemoryLocation(Set<Interval> unhandled, Interval current) {
        Map<Register.Physical, Integer> weightMap = new HashMap<>(Iterables.size(info.isa.allIntegerRegs()));
        for (Register.Physical physical : info.isa.allIntegerRegs()) {
            weightMap.put(physical, 0);
        }
        Set<Interval> combined = new HashSet<>(active);
        combined.addAll(inactive);
        for (Interval interval : unhandled) {
            if (interval.isFixed()) {
                combined.add(interval);
            }
        }
        for (Interval interval : combined) {
            if (interval.overlaps(current) && interval.getReg() instanceof MachineOperand.Register(Register.Physical physical)) {
                if (interval.getWeight() == Integer.MAX_VALUE) {
                    weightMap.put(physical, Integer.MAX_VALUE);
                } else {
                    weightMap.put(physical, weightMap.get(physical) + interval.getWeight());
                }
            }
        }

        Comparator<Register.Physical> comparator = Comparator
                .<Register.Physical>comparingInt(weightMap::get)
                .thenComparing(Comparator.naturalOrder());
        Register.Physical r = weightMap.keySet().stream().min(comparator).get();
        if (current.getWeight() < weightMap.get(r)) {
            // Assign a memory location to current:
            current.setReg(info.createStackSlot(8));
            handled.add(current);
        } else {
            MachineOperand rop = new MachineOperand.Register(r);
            // Assign memory locations to the intervals occupied by r.
            // Move all active or inactive intervals to which r was assigned to handled
            // and assign memory locations to them.
            var it = active.iterator();
            while (it.hasNext()) {
                Interval interval = it.next();
                if (interval.overlaps(current) && interval.getReg().equals(rop)) {
                    interval.setReg(info.createStackSlot(8));
                    it.remove();
                    handled.add(interval);
                }
            }
            it = inactive.iterator();
            while (it.hasNext()) {
                Interval interval = it.next();
                if (interval.overlaps(current) && interval.getReg().equals(rop)) {
                    interval.setReg(info.createStackSlot(8));
                    it.remove();
                    handled.add(interval);
                }
            }
            current.setReg(rop);
            active.add(current);
        }
    }
}
