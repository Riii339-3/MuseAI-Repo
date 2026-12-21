package io.github.riiimc.createnucleartech.registry;

import io.github.riiimc.createnucleartech.CNT;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * All item registrations.
 *
 * <p>{@link #CREATIVE_ORDER} keeps the creative tab ordering stable and readable; every entry
 * registered through {@link #simple(String)} / {@link #blockItem(String, DeferredHolder)} is added to it.
 */
public final class ModItems {

    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, CNT.ID);

    /** Items shown in the mod's creative tab, in registration order. */
    static final List<DeferredHolder<Item, ? extends Item>> CREATIVE_ORDER = new ArrayList<>();

    // Phase 1 - materials -------------------------------------------------
    public static final DeferredHolder<Item, Item> STEEL_INGOT = simple("steel_ingot");
    public static final DeferredHolder<Item, BlockItem> STEEL_BLOCK = blockItem("steel_block", ModBlocks.STEEL_BLOCK);

    private ModItems() {
    }

    // ---------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------

    static DeferredHolder<Item, Item> simple(String name) {
        DeferredHolder<Item, Item> holder = ITEMS.register(name, () -> new Item(new Item.Properties()));
        CREATIVE_ORDER.add(holder);
        return holder;
    }

    static DeferredHolder<Item, BlockItem> blockItem(String name, DeferredHolder<Block, ? extends Block> block) {
        DeferredHolder<Item, BlockItem> holder = ITEMS.register(name,
                () -> new BlockItem(block.get(), new Item.Properties()));
        CREATIVE_ORDER.add(holder);
        return holder;
    }
}
