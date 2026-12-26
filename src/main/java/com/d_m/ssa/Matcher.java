package com.d_m.ssa;

import com.d_m.code.Operator;
import com.google.common.collect.Iterables;

import java.util.Objects;

@FunctionalInterface
public interface Matcher<T> {
    boolean matches(T value);

    class Captures<T> {
        private T data;

        public T get() {
            return data;
        }

        public boolean set(T data) {
            this.data = data;
            return true;
        }
    }

    default Matcher<T> or(Matcher<T> matcher) {
        return (value) -> this.matches(value) || matcher.matches(value);
    }

    default Matcher<T> and(Matcher<T> matcher) {
        return (value) -> this.matches(value) && matcher.matches(value);
    }

    static <T> boolean match(T value, Matcher<T> pattern) {
        return pattern.matches(value);
    }

    static Matcher<Value> value() {
        return Objects::nonNull;
    }

    static <T extends Value> Matcher<T> any(Captures<T> captures) {
        return (value) -> value != null && captures.set(value);
    }

    static <T extends Value> Matcher<T> bind(T binding) {
        return (value) -> value != null && value.equals(binding);
    }

    static Matcher<Value> constInt(Captures<Integer> captures) {
        return (value) -> value instanceof ConstantInt c && captures.set(c.getValue());
    }

    static Matcher<Value> zero() {
        return (value) -> value instanceof ConstantInt c && c.getValue() == 0;
    }

    static Matcher<Value> one() {
        return (value) -> value instanceof ConstantInt c && c.getValue() == 1;
    }

    static Matcher<Value> intt(int n) {
        return (value) -> value instanceof ConstantInt c && c.getValue() == n;
    }

    static Matcher<Value> uop(Captures<Operator> op, Matcher<Value> arg) {
        return (value) -> value instanceof Instruction instruction
                && Iterables.size(instruction.operands()) == 1
                && op.set(instruction.getOperator())
                && arg.matches(instruction.getOperand(0).getValue());
    }

    static Matcher<Value> uop(Operator op, Matcher<Value> arg) {
        Captures<Operator> captures = new Captures<>();
        return (value) -> uop(captures, arg).matches(value) && captures.get() == op;
    }

    static Matcher<Value> bop(Captures<Operator> op, Matcher<Value> lhs, Matcher<Value> rhs) {
        return (value) -> value instanceof Instruction instruction
                && Iterables.size(instruction.operands()) == 2
                && op.set(instruction.getOperator())
                && lhs.matches(instruction.getOperand(0).getValue())
                && rhs.matches(instruction.getOperand(1).getValue());
    }

    static Matcher<Value> bop(Operator op, Matcher<Value> lhs, Matcher<Value> rhs) {
        Captures<Operator> captures = new Captures<>();
        return (value) -> bop(captures, lhs, rhs).matches(value) && captures.get() == op;
    }

    static Matcher<Value> neg(Matcher<Value> arg) {
        return uop(Operator.NEG, arg);
    }

    static Matcher<Value> not(Matcher<Value> arg) {
        return uop(Operator.NOT, arg);
    }

    static Matcher<Value> add(Matcher<Value> lhs, Matcher<Value> rhs) {
        return bop(Operator.ADD, lhs, rhs);
    }

    static Matcher<Value> sub(Matcher<Value> lhs, Matcher<Value> rhs) {
        return bop(Operator.SUB, lhs, rhs);
    }

    static Matcher<Value> mul(Matcher<Value> lhs, Matcher<Value> rhs) {
        return bop(Operator.MUL, lhs, rhs);
    }

    static Matcher<Value> div(Matcher<Value> lhs, Matcher<Value> rhs) {
        return bop(Operator.DIV, lhs, rhs);
    }

    static Matcher<Value> and(Matcher<Value> lhs, Matcher<Value> rhs) {
        return bop(Operator.AND, lhs, rhs);
    }

    static Matcher<Value> or(Matcher<Value> lhs, Matcher<Value> rhs) {
        return bop(Operator.OR, lhs, rhs);
    }

    static Matcher<Value> lt(Matcher<Value> lhs, Matcher<Value> rhs) {
        return bop(Operator.LT, lhs, rhs);
    }

    static Matcher<Value> le(Matcher<Value> lhs, Matcher<Value> rhs) {
        return bop(Operator.LE, lhs, rhs);
    }

    static Matcher<Value> gt(Matcher<Value> lhs, Matcher<Value> rhs) {
        return bop(Operator.GT, lhs, rhs);
    }

    static Matcher<Value> ge(Matcher<Value> lhs, Matcher<Value> rhs) {
        return bop(Operator.GE, lhs, rhs);
    }

    static Matcher<Value> eq(Matcher<Value> lhs, Matcher<Value> rhs) {
        return bop(Operator.EQ, lhs, rhs);
    }

    static Matcher<Value> ne(Matcher<Value> lhs, Matcher<Value> rhs) {
        return bop(Operator.NE, lhs, rhs);
    }
}
