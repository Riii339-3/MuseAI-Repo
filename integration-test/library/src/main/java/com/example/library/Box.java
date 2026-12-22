package com.example.library;

import java.util.function.Supplier;

/** Collects what is awkward to translate. */
public class Box<T extends Comparable<T>> implements Supplier<T> {
    public T value;

    public Box(T value) {
        this.value = value;
    }

    @Override
    public T get() {
        return value;
    }

    public boolean delete(T expected) {
        if (value == null || value.compareTo(expected) != 0) {
            return false;
        }
        value = null;
        return true;
    }

    public static <A extends Comparable<A>> Box<A> of(A value) {
        return new Box<>(value);
    }

    public String describe(boolean flag) {
        return "boolean " + flag;
    }

    public String describe(String text) {
        return "String " + text;
    }

    public String describe(long number) {
        return "long " + number;
    }

    public String describe(Object... values) {
        return "varargs " + values.length;
    }

    /** Same simple name as a type parameter of the outer class, and generic itself. */
    public static class Entry<T> {
        public T key;
        public static final char LETTER = 'x';
        public static final float NOT_A_NUMBER = Float.NaN;
    }

    public static class Bits {
        public static int[] reverse(int[] in) {
            int[] out = new int[in.length];
            for (int i = 0; i < in.length; i++) {
                out[i] = in[in.length - 1 - i];
            }
            return out;
        }

        public static byte asByte(byte b) {
            return b;
        }

        public static short asShort(short s) {
            return s;
        }

        public static char asChar(char c) {
            return c;
        }

        public static double sum(float a, double b, long c) {
            return a + b + c;
        }

        public static String[][] table() {
            return new String[][] {{"a", "b"}, {"c"}};
        }
    }

    /** Must not appear: excluded in the build script. */
    public static class Hidden {
        public static Hidden create() {
            return new Hidden();
        }
    }

    public static Hidden hidden() {
        return new Hidden();
    }

    public static void excludedMethod() {}
}
