package net.minecraft.core;

public class BlockPos {
    public static final BlockPos ZERO = new BlockPos(0, 0, 0);
    public static final int PACKED_X_LENGTH = 26;
    public static final long MIN = Long.MIN_VALUE;
    public static final double HALF = 0.5;
    public static final String NAME = "pos \"??/\" \u00e4\u6771";

    public int x;
    public int y;
    public int z;

    public BlockPos(int x, int y, int z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public BlockPos offset(int dx, int dy, int dz) {
        return new BlockPos(x + dx, y + dy, z + dz);
    }

    public BlockPos offset(BlockPos by) {
        return offset(by.x, by.y, by.z);
    }

    public long asLong() {
        return ((long) x << 38) | ((long) z & 0x3FFFFFF) << 12 | y & 0xFFF;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof BlockPos && ((BlockPos) other).asLong() == asLong();
    }

    @Override
    public int hashCode() {
        return Long.hashCode(asLong());
    }
}
