package io.github.riiimc.createnucleartech;

import io.github.riiimc.createnucleartech.data.FuelData;
import io.github.riiimc.createnucleartech.data.MachineProcesses;
import io.github.riiimc.createnucleartech.radiation.RadiationSources;
import io.github.riiimc.createnucleartech.registry.ModArmorMaterials;
import io.github.riiimc.createnucleartech.registry.ModAttachments;
import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import io.github.riiimc.createnucleartech.registry.ModBlocks;
import io.github.riiimc.createnucleartech.registry.ModCreativeTabs;
import io.github.riiimc.createnucleartech.registry.ModFluids;
import io.github.riiimc.createnucleartech.registry.ModItems;
import io.github.riiimc.createnucleartech.registry.ModMenuTypes;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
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
        ModArmorMaterials.ARMOR_MATERIALS.register(modEventBus);
        ModFluids.register(modEventBus);
        ModBlocks.BLOCKS.register(modEventBus);
        ModBlockEntities.BLOCK_ENTITIES.register(modEventBus);
        ModItems.ITEMS.register(modEventBus);
        ModAttachments.ATTACHMENTS.register(modEventBus);
        ModMenuTypes.MENUS.register(modEventBus);
        ModCreativeTabs.TABS.register(modEventBus);

        modEventBus.addListener(this::commonSetup);
        LOGGER.info("Create Nuclear Tech: registering content");
    }

    private void commonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            MachineProcesses.bootstrap();
            FuelData.bootstrap();
            RadiationSources.bootstrap();
            LOGGER.info("Create Nuclear Tech: {} fluids, {} items ready", ModFluids.ALL.size(),
                    ModItems.CREATIVE_ORDER.size());
        });
    }
}
