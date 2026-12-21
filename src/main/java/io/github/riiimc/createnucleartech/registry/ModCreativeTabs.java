package io.github.riiimc.createnucleartech.registry;

import io.github.riiimc.createnucleartech.CNT;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModCreativeTabs {

    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, CNT.ID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> MAIN = TABS.register("main",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup." + CNT.ID + ".main"))
                    .icon(() -> new ItemStack(ModItems.URANIUM_FUEL_ROD.get()))
                    .displayItems((parameters, output) -> {
                        ModItems.CREATIVE_ORDER.forEach(holder -> {
                            if (holder.isBound()) {
                                output.accept(holder.get());
                            }
                        });
                        ModFluids.ALL_BUCKETS.forEach(holder -> {
                            if (holder.isBound()) {
                                output.accept(holder.get());
                            }
                        });
                    })
                    .build());

    private ModCreativeTabs() {
    }
}
