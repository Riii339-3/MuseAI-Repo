package net.minecraft.network.chat;

public interface Component {
    Component EMPTY = literal("");

    static MutableComponent literal(String text) {
        return new MutableComponent(text);
    }

    String getString();

    default Component copy() {
        return literal(getString());
    }
}
