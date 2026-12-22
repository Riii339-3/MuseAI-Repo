package net.minecraft.network.chat;

public final class MutableComponent implements Component {
    private final StringBuilder text;

    MutableComponent(String text) {
        this.text = new StringBuilder(text);
    }

    public MutableComponent append(Component other) {
        text.append(other.getString());
        return this;
    }

    public MutableComponent append(String other) {
        text.append(other);
        return this;
    }

    @Override
    public String getString() {
        return text.toString();
    }
}
