package io.github.riiimc.createnucleartech.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.riiimc.createnucleartech.CNT;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Headless client smoke test.
 *
 * <p>Started by CI with {@code CNT_SMOKE=1} under xvfb. Once the title screen is up (which means the
 * resource reload and the whole client bootstrap succeeded) it validates every asset of the mod and
 * exits with a status code.
 *
 * <p>This catches the class of bug that never shows up in a server-side test:
 *
 * <ul>
 *   <li>items or blocks whose model does not exist (purple/black cube in game)</li>
 *   <li>blockstates that mention a property the block does not have - the model loader then silently
 *       falls back to "missing model"</li>
 *   <li>missing GUI textures / lang files (the GUI would crash on open)</li>
 * </ul>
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
            checkBlockstates(mc, problems);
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

    private static List<Item> ourItems() {
        List<Item> items = new ArrayList<>();
        for (Item item : BuiltInRegistries.ITEM) {
            if (BuiltInRegistries.ITEM.getKey(item).getNamespace().equals(CNT.ID)) {
                items.add(item);
            }
        }
        return items;
    }

    private static List<Block> ourBlocks() {
        List<Block> blocks = new ArrayList<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            if (BuiltInRegistries.BLOCK.getKey(block).getNamespace().equals(CNT.ID)) {
                blocks.add(block);
            }
        }
        return blocks;
    }

    private static void checkResources(Minecraft mc, List<String> problems) {
        List<ResourceLocation> resources = List.of(
                ResourceLocation.fromNamespaceAndPath(CNT.ID, "textures/gui/machine.png"),
                ResourceLocation.fromNamespaceAndPath(CNT.ID, "textures/gui/slot.png"),
                ResourceLocation.fromNamespaceAndPath(CNT.ID, "models/block/steel_casing.json"),
                ResourceLocation.fromNamespaceAndPath(CNT.ID, "lang/en_us.json"),
                ResourceLocation.fromNamespaceAndPath(CNT.ID, "lang/ja_jp.json"),
                ResourceLocation.fromNamespaceAndPath(CNT.ID, "textures/models/armor/hazmat_layer_1.png"),
                ResourceLocation.fromNamespaceAndPath(CNT.ID, "textures/models/armor/hazmat_layer_2.png"));
        for (ResourceLocation resource : resources) {
            if (mc.getResourceManager().getResource(resource).isEmpty()) {
                problems.add("missing resource " + resource);
            }
        }
    }

    private static void checkModels(Minecraft mc, List<String> problems) {
        BakedModel missing = mc.getModelManager().getMissingModel();

        List<Item> items = ourItems();
        for (Item item : items) {
            ItemStack stack = new ItemStack(item);
            BakedModel model = mc.getItemRenderer().getModel(stack, null, null, 0);
            if (model == missing) {
                problems.add("item has no model: " + BuiltInRegistries.ITEM.getKey(item));
            }
        }

        List<Block> blocks = ourBlocks();
        for (Block block : blocks) {
            BakedModel model = mc.getBlockRenderer().getBlockModel(block.defaultBlockState());
            if (model == missing) {
                problems.add("block has no model: " + BuiltInRegistries.BLOCK.getKey(block));
            }
        }
        System.out.println("SMOKE checked " + items.size() + " items and " + blocks.size() + " blocks");
    }

    /** Every property mentioned in a blockstate file must exist on the block. */
    private static void checkBlockstates(Minecraft mc, List<String> problems) {
        int checked = 0;
        for (Block block : ourBlocks()) {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
            ResourceLocation file =
                    ResourceLocation.fromNamespaceAndPath(id.getNamespace(), "blockstates/" + id.getPath() + ".json");
            var resource = mc.getResourceManager().getResource(file);
            if (resource.isEmpty()) {
                continue;
            }
            Set<String> declared = new HashSet<>();
            for (Property<?> property : block.getStateDefinition().getProperties()) {
                declared.add(property.getName());
            }
            try (Reader reader = resource.get().openAsReader()) {
                JsonElement root = JsonParser.parseReader(reader);
                if (!root.isJsonObject()) {
                    problems.add("blockstate " + id + " is not a json object");
                    continue;
                }
                JsonObject json = root.getAsJsonObject();
                if (!json.has("variants")) {
                    continue;
                }
                for (Map.Entry<String, JsonElement> entry : json.getAsJsonObject("variants").entrySet()) {
                    for (String part : entry.getKey().split(",")) {
                        if (!part.contains("=")) {
                            continue;
                        }
                        String property = part.split("=")[0].trim();
                        if (!declared.contains(property)) {
                            problems.add("blockstate " + id + " uses unknown property '" + property
                                    + "' (block has " + declared + ")");
                        }
                    }
                }
            } catch (Exception e) {
                problems.add("blockstate " + id + " could not be read: " + e);
            }
            checked++;
        }
        System.out.println("SMOKE checked " + checked + " blockstates");
    }
}
