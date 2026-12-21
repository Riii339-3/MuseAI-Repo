package io.github.riiimc.createnucleartech.registry;

import com.mojang.serialization.Codec;
import io.github.riiimc.createnucleartech.CNT;
import java.util.function.Supplier;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/** Per-player data. */
public final class ModAttachments {

    public static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, CNT.ID);

    /** Accumulated radiation dose, 0..1000. Serialised so it survives a relog. */
    public static final Supplier<AttachmentType<Float>> RADIATION = ATTACHMENTS.register("radiation",
            () -> AttachmentType.builder(() -> 0.0f)
                    .serialize(Codec.FLOAT)
                    .copyOnDeath()
                    .build());

    private ModAttachments() {
    }
}
