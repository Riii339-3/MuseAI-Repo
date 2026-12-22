package net.minecraft.server.level;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

public class ServerPlayer extends Player {
    public static int count;

    public final List<String> received = new ArrayList<>();
    protected int secret = 42;
    private final UUID uuid;
    private BlockPos position = BlockPos.ZERO;

    public ServerPlayer(UUID uuid) {
        this.uuid = uuid;
        count++;
    }

    public UUID getUUID() {
        return uuid;
    }

    public void sendSystemMessage(Component message) {
        received.add(message.getString());
    }

    public BlockPos blockPosition() {
        return position;
    }

    public void teleportTo(BlockPos position) {
        if (position == null) {
            throw new IllegalArgumentException("no position \u6771");
        }
        this.position = position;
    }

    public GameType gameMode() {
        return GameType.CREATIVE;
    }
}
