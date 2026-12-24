package com.example.library;

/** Every kind of field. */
public class Fields extends FieldsBase<String> {
    public boolean flag;
    public byte tiny = -128;
    public short small = -32768;
    public int number = 1;
    public long large = Long.MIN_VALUE;
    public float real = 0.1f;
    public double precise = 0.1;
    public char letter = '\u6771';

    public String text = "\u6771\uD83D\uDE00\0";
    public String nothing;
    @NotNull public String label = "label";
    /** The annotation is wrong. */
    @NotNull public String broken;
    /** Known from the build script. */
    public String configured = "configured";

    public Fields next;
    @NotNull public Object lock = new Object();
    public Bounded<Integer> bounded = new Bounded<>();

    public int[] numbers = {1, 2, 3};
    public char[] letters = {'a', 'b'};
    public String[] names = {"a", null};
    public int[][] table = {{1}, {2, 3}};

    public final int id;
    public final String title;
    public volatile int ticks;
    public transient int cache = 4;
    public boolean isRemoved;
    int hidden = 9;

    public static int count;
    public static String owner;
    public static Fields current;
    /** A compile-time constant, which javac copies to where it is used. */
    public static final int MAX_VALUE = 100;
    /** The same at run time, but the class file does not know the value. */
    public static final int START = Integer.parseInt("7");
    public static final String GREETING = "hi";
    public static final Fields DEFAULT = new Fields(1);
    public static final Fields UNKNOWN = null;

    /** Same names as in the superclass. */
    public int shared = 33;
    public static int total = 6;

    /** Same name as a method. */
    public int value = 1;

    /** The usual name would be fine, but the build script wants another. */
    public int renamed = 8;

    public Fields(int id) {
        this.id = id;
        this.title = "title " + id;
    }

    public int value() {
        return 1000;
    }

    public int size() {
        return -1;
    }

    public class Inner {
        public int depth = 1;
    }

    /** Generics are gone at run time: the JVM only knows that this is a Number. */
    public static class Bounded<N extends Number> {
        public N amount;
    }

    /** Used by several threads at once. */
    public static class Contended {
        public int number;
        public static String text;
    }

    /** Fails to initialise. */
    public static class Failing {
        /** The quotes keep Jenny away from this class: it would initialise it together with all others. */
        public static final String NOTE = "\"";
        public static int number = Integer.parseInt("not a number");
    }
}
