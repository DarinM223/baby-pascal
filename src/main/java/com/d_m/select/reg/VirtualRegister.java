package com.d_m.select.reg;

public final class VirtualRegister implements Register {
    public final int registerNumber;
    public final RegisterClass registerClass;
    public final RegisterConstraint constraint;
    private VirtualRegister link;

    public VirtualRegister(int registerNumber, RegisterClass registerClass, RegisterConstraint constraint) {
        this.registerNumber = registerNumber;
        this.registerClass = registerClass;
        this.constraint = constraint;
        this.link = null;
    }

    @Override
    public String toString() {
        return "vreg" + registerNumber + " " + registerClass;
    }
}
