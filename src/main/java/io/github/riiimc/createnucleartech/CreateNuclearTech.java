package io.github.riiimc.createnucleartech;

import io.github.riiimc.createnucleartech.registry.ModBlocks;
import io.github.riiimc.createnucleartech.registry.ModCreativeTabs;
import io.github.riiimc.createnucleartech.registry.ModItems;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Create Nuclear Tech - nuclear industry for Create, kinetic (SU) only.
 *
 * <p>Design notes live in {@code docs/DESIGN.md}.
 */
@Mod(CNT.ID)
public class CreateNuclearTech {

    public static final Logger LOGGER = LoggerFactory.getLogger("CreateNuclearTech");

    public CreateNuclearTech(IEventBus modEventBus, ModContainer modContainer) {
        ModBlocks.BLOCKS.register(modEventBus);
        ModItems.ITEMS.register(modEventBus);
        ModCreativeTabs.TABS.register(modEventBus);

        LOGGER.info("Create Nuclear Tech: registering content");
    }
}
