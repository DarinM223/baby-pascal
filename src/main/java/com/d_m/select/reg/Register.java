package com.d_m.select.reg;

public sealed interface Register permits Register.Physical, VirtualRegister {
    record Physical(int registerNumber, RegisterClass registerClass) implements Register, Comparable<Register.Physical> {
        @Override
        public int compareTo(Physical o) {
            return Integer.compare(registerNumber, o.registerNumber);
        }
    }
}
