package io.github.riiimc.createnucleartech.client;

import io.github.riiimc.createnucleartech.CNT;
import io.github.riiimc.createnucleartech.registry.ModBlocks;
import io.github.riiimc.createnucleartech.registry.ModItems;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.registries.DeferredHolder;

/**
 * Headless client smoke test.
 *
 * <p>Started by CI with {@code CNT_SMOKE=1} under xvfb. Once the title screen is up (which means the
 * resource reload and the whole client bootstrap succeeded) it verifies that the mod's assets exist
 * and that every item and block resolves to a real baked model, then exits with a status code.
 *
 * <p>This catches the class of bug that never shows up in a server-side test: missing textures,
 * models whose parent does not exist, blockstates referring to unknown models and broken GUI
 * textures.
 */
@EventBusSubscriber(modid = CNT.ID, bus = EventBusSubscriber.Bus.GAME, value = Dist.CLIENT)
public final class ClientSmokeTest {

    private static int ticks;
    private static boolean finished;

    private ClientSmokeTest() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (finished || System.getenv("CNT_SMOKE") == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof TitleScreen)) {
            return;
        }
        ticks++;
        if (ticks < 40) {
            return; // let the title screen and the panorama settle
        }
        finished = true;

        List<String> problems = new ArrayList<>();
        try {
            checkResources(mc, problems);
            checkModels(mc, problems);
        } catch (Throwable t) {
            t.printStackTrace();
            problems.add("smoke test crashed: " + t);
        }

        for (String problem : problems) {
            System.out.println("SMOKE FAIL " + problem);
        }
        System.out.println("SMOKE RESULT: " + (problems.isEmpty() ? "PASS" : "FAIL"));
        System.out.flush();
        System.err.flush();
        Runtime.getRuntime().halt(problems.isEmpty() ? 0 : 1);
    }

    private static void checkResources(Minecraft mc, List<String> problems) {
        List<ResourceLocation> resources = List.of(
                ResourceLocation.fromNamespaceAndPath(CNT.ID, "textures/gui/machine.png"),
                ResourceLocation.fromNamespaceAndPath(CNT.ID, "textures/gui/slot.png"),
                ResourceLocation.fromNamespaceAndPath(CNT.ID, "models/block/steel_casing.json"),
                ResourceLocation.fromNamespaceAndPath(CNT.ID, "blockstates/gas_centrifuge.json"),
                ResourceLocation.fromNamespaceAndPath(CNT.ID, "lang/en_us.json"),
                ResourceLocation.fromNamespaceAndPath(CNT.ID, "lang/ja_jp.json"));
        for (ResourceLocation resource : resources) {
            if (mc.getResourceManager().getResource(resource).isEmpty()) {
                problems.add("missing resource " + resource);
            }
        }
    }

    private static void checkModels(Minecraft mc, List<String> problems) throws IllegalAccessException {
        BakedModel missing = mc.getModelManager().getMissingModel();

        List<Item> items = new ArrayList<>();
        for (DeferredHolder<?, ?> holder : holders(ModItems.class)) {
            if (holder.get() instanceof Item item) {
                items.add(item);
            }
        }
        for (Item item : items) {
            ItemStack stack = new ItemStack(item);
            BakedModel model = mc.getItemRenderer().getModel(stack, null, null, 0);
            if (model == missing) {
                problems.add("item has no model: " + item.builtInRegistryHolder().key().location());
            }
        }

        List<Block> blocks = new ArrayList<>();
        for (DeferredHolder<?, ?> holder : holders(ModBlocks.class)) {
            if (holder.get() instanceof Block block) {
                blocks.add(block);
            }
        }
        for (Block block : blocks) {
            BakedModel model = mc.getBlockRenderer().getBlockModel(block.defaultBlockState());
            if (model == missing) {
                problems.add("block has no model: " + block.builtInRegistryHolder().key().location());
            }
        }
        System.out.println("SMOKE checked " + items.size() + " items and " + blocks.size() + " blocks");
    }

    private static List<DeferredHolder<?, ?>> holders(Class<?> registryClass) throws IllegalAccessException {
        List<DeferredHolder<?, ?>> found = new ArrayList<>();
        for (Field field : registryClass.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            if (!DeferredHolder.class.isAssignableFrom(field.getType())) {
                continue;
            }
            field.setAccessible(true);
            if (field.get(null) instanceof DeferredHolder<?, ?> holder) {
                found.add(holder);
            }
        }
        return found;
    }
}
