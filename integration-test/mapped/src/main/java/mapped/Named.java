package mapped;

/** What the mod is compiled against. */
public class Named {
    public int counter;

    public Named self(Named other) {
        return other;
    }

    public static String greeting() {
        return "named";
    }
}
