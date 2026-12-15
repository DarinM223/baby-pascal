package com.d_m.regalloc.linear;

import com.d_m.select.instr.MachineOperand;
import com.d_m.select.reg.Register;

public interface RegisterMapping {
    Register.Virtual virtualRegisterRep(Register.Virtual reg);
    MachineOperand lookupVirtualRegister(Register.Virtual reg);
}
