package com.example.library;

/** What {@link Fields} inherits. */
public class FieldsBase<T> extends FieldsRoot {
    public int playerName = 11;
    public T item;
    /** Hidden by a field of another type. */
    public T shared;
    /** Hidden by a method in Rust, where both would have the same name. */
    public int size = 3;
    public static int total = 5;
    protected String secret = "protected";

    /** Whatever happens to the field of the same name in a derived class, this is the one here. */
    public T readShared() {
        return shared;
    }

    public static int readTotal() {
        return total;
    }
}
