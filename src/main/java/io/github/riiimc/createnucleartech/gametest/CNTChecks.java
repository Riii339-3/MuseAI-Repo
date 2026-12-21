package io.github.riiimc.createnucleartech.gametest;

import io.github.riiimc.createnucleartech.CNT;
import io.github.riiimc.createnucleartech.content.bomb.NuclearExplosion;
import io.github.riiimc.createnucleartech.content.bomb.NukeStage;
import io.github.riiimc.createnucleartech.content.centrifuge.GasCentrifugeBlockEntity;
import io.github.riiimc.createnucleartech.content.centrifuge.KineticCentrifugeBlockEntity;
import io.github.riiimc.createnucleartech.content.reactor.ChicagoPileControllerBlockEntity;
import io.github.riiimc.createnucleartech.content.reactor.ZirnoxBlockEntity;
import io.github.riiimc.createnucleartech.content.turbine.SteamTurbineBlockEntity;
import io.github.riiimc.createnucleartech.data.FuelData;
import io.github.riiimc.createnucleartech.data.MachineProcesses;
import io.github.riiimc.createnucleartech.machine.IMachineHost;
import io.github.riiimc.createnucleartech.machine.menu.MachineMenu;
import io.github.riiimc.createnucleartech.radiation.Radiation;
import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import io.github.riiimc.createnucleartech.registry.ModBlocks;
import io.github.riiimc.createnucleartech.registry.ModFluids;
import io.github.riiimc.createnucleartech.registry.ModItems;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * Runtime self checks for Create Nuclear Tech.
 *
 * <p>Every check runs isolated: a failure is collected and the remaining checks still execute, so a
 * single CI run reports as many problems as possible. The same code is driven by three harnesses:
 *
 * <ul>
 *   <li>{@code runGameTestServer} - vanilla game tests (see {@link CNTGameTests})</li>
 *   <li>a dedicated server started with {@code CNT_SELFTEST=1} (see {@link CNTSelfTest})</li>
 *   <li>the client smoke test only runs the first, cheap subset (see {@code ClientSmokeTest})</li>
 * </ul>
 */
public final class CNTChecks {

    /** A single check; may throw anything, failures are reported with the exception message. */
    public interface Check {
        void run() throws Exception;
    }

    public record Outcome(List<String> passes, List<String> failures) {
        public boolean ok() {
            return failures.isEmpty();
        }
    }

    private CNTChecks() {
    }

    // ------------------------------------------------------------------ driver

    public static Outcome runAll(ServerLevel level) {
        List<String> passes = new ArrayList<>();
        List<String> failures = new ArrayList<>();

        run(passes, failures, "block_items", CNTChecks::blockItems);
        run(passes, failures, "fluid_sets", CNTChecks::fluidSets);
        run(passes, failures, "process_tables", CNTChecks::processTables);
        run(passes, failures, "block_entities", () -> blockEntities(level));
        run(passes, failures, "nbt_roundtrip", () -> nbtRoundTrip(level));
        run(passes, failures, "loot_drops", () -> lootDrops(level));
        run(passes, failures, "recipes", () -> recipes(level));
        run(passes, failures, "worldgen", () -> worldgen(level));
        run(passes, failures, "gas_centrifuge", () -> gasCentrifuge(level));
        run(passes, failures, "kinetic_centrifuge", () -> kineticCentrifuge(level));
        run(passes, failures, "steam_turbine", () -> steamTurbine(level));
        run(passes, failures, "zirnox_steam", () -> zirnoxSteam(level));
        run(passes, failures, "chicago_structure", () -> chicagoStructure(level));
        run(passes, failures, "radiation", () -> radiation(level));
        run(passes, failures, "nuke_explosion", () -> nukeExplosion(level));

        return new Outcome(passes, failures);
    }

    private static void run(List<String> passes, List<String> failures, String name, Check check) {
        try {
            check.run();
            passes.add(name);
        } catch (Throwable t) {
            String message = t.getMessage();
            failures.add(name + ": " + (message == null ? t.toString() : message));
        }
    }

    // ------------------------------------------------------------------ helpers

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    /** A free spot in the air that is safe to build in during tests. */
    static BlockPos spot(ServerLevel level, int index) {
        BlockPos spawn = level.getSharedSpawnPos();
        int x = spawn.getX() + 96 + (index % 12) * 6;
        int z = spawn.getZ() + 96 + (index / 12) * 6;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) + 8;
        return new BlockPos(x, y, z);
    }

    static List<DeferredHolder<?, ?>> holders(Class<?> registryClass) throws IllegalAccessException {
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

    static List<Block> allBlocks() throws IllegalAccessException {
        List<Block> blocks = new ArrayList<>();
        for (DeferredHolder<?, ?> holder : holders(ModBlocks.class)) {
            if (holder.get() instanceof Block block) {
                blocks.add(block);
            }
        }
        for (ModFluids.FluidSet set : ModFluids.ALL) {
            if (set.block != null && set.block.isBound()) {
                blocks.add(set.block.get());
            }
        }
        return blocks;
    }

    /** Registry paths of the fluids; their liquid blocks are the only blocks without an item. */
    static java.util.Set<String> fluidNames() {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (ModFluids.FluidSet set : ModFluids.ALL) {
            names.add(set.getName());
        }
        return names;
    }

    static List<BlockEntityType<?>> allBlockEntityTypes() throws IllegalAccessException {
        List<BlockEntityType<?>> types = new ArrayList<>();
        for (DeferredHolder<?, ?> holder : holders(ModBlockEntities.class)) {
            if (holder.get() instanceof BlockEntityType<?> type) {
                types.add(type);
            }
        }
        return types;
    }

    static void clear(ServerLevel level, BlockPos pos) {
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
    }

    // ------------------------------------------------------------------- checks

    static void blockItems() throws Exception {
        List<Block> blocks = allBlocks();
        check(!blocks.isEmpty(), "no blocks discovered");
        for (Block block : blocks) {
            if (block == Blocks.AIR) {
                continue;
            }
            ResourceLocation id = block.builtInRegistryHolder().key().location();
            if (!id.getNamespace().equals(CNT.ID)) {
                continue;
            }
            if (fluidNames().contains(id.getPath())) {
                continue; // liquid blocks are placed with a bucket and have no block item
            }
            check(block.asItem() != Items.AIR, "block without item: " + id);
        }

        int items = 0;
        for (DeferredHolder<?, ?> holder : holders(ModItems.class)) {
            if (holder.get() instanceof net.minecraft.world.item.Item) {
                items++;
            }
        }
        check(items >= 60, "unexpectedly few items: " + items);
    }

    static void fluidSets() {
        check(ModFluids.ALL.size() >= 10, "expected 10+ fluids, got " + ModFluids.ALL.size());
        for (ModFluids.FluidSet set : ModFluids.ALL) {
            check(set.type.isBound(), "fluid type not bound: " + set.getName());
            check(set.still.isBound(), "still fluid not bound: " + set.getName());
            check(set.flowing.isBound(), "flowing fluid not bound: " + set.getName());
            check(set.still.get() != null, "still fluid null: " + set.getName());
            check(ModFluids.setOf(set.still.get()) == set, "setOf lookup broken for " + set.getName());
            check(ModFluids.tintOf(set.still.get()) == set.getTint(), "tint mismatch for " + set.getName());
            if (set.hasBucket()) {
                check(set.block != null && set.block.isBound(), "liquid block not bound: " + set.getName());
                check(set.bucketItem != null && set.bucketItem.isBound(),
                        "bucket item not bound: " + set.getName());
                check(set.still.get().getBucket() == set.bucketItem.get(),
                        "fluid bucket mismatch: " + set.getName());
            } else {
                check(set.block == null, "unexpected liquid block for " + set.getName());
            }
        }
        check(ModFluids.STEAM_TIERS.size() == 3, "steam tiers must be 3");
    }

    static void processTables() {
        MachineProcesses.GasProcess uf6 =
                MachineProcesses.findGas(new FluidStack(ModFluids.UF6.still.get(), 1000));
        check(uf6 != null, "no gas process for UF6");
        int in = uf6.inputAmount();
        int out = uf6.fluidOutputs().stream().mapToInt(FluidStack::getAmount).sum();
        check(in == 1000, "UF6 input amount changed: " + in);
        check(out == 1000, "UF6 mass balance broken: in=" + in + " out=" + out);
        check(uf6.fluidOutputs().size() == 2, "UF6 must yield enriched + depleted");

        check(MachineProcesses.findGas(new FluidStack(Fluids.WATER, 1000)) != null,
                "no heavy water process for plain water");
        check(MachineProcesses.findGas(new FluidStack(ModFluids.HEAVY_WATER.still.get(), 1000)) != null,
                "no tritium process for heavy water");
        check(MachineProcesses.findGas(new FluidStack(Fluids.LAVA, 1000)) == null,
                "lava must not be a gas centrifuge input");

        check(MachineProcesses.findKinetic(new ItemStack(ModItems.DEPLETED_FUEL_ROD.get())) != null,
                "depleted fuel rod must be reprocessable");
        check(MachineProcesses.findKinetic(new ItemStack(Items.STONE)) == null,
                "stone must not be reprocessable");
        check(!MachineProcesses.kineticProcesses().isEmpty(), "kinetic process table empty");

        check(FuelData.isFuel(new ItemStack(ModItems.URANIUM_FUEL_ROD.get())), "uranium rod is not fuel");
        check(FuelData.isFuel(new ItemStack(ModItems.ENRICHED_URANIUM_FUEL_ROD.get())),
                "enriched rod is not fuel");
        check(!FuelData.isFuel(new ItemStack(Items.STICK)), "stick must not be fuel");
        for (var entry : FuelData.all().entrySet()) {
            check(!entry.getValue().spent().isEmpty(), "fuel without spent item: " + entry.getKey());
        }
    }

    static void blockEntities(ServerLevel level) throws Exception {
        List<BlockEntityType<?>> types = allBlockEntityTypes();
        check(types.size() >= 10, "expected 10+ block entity types, got " + types.size());

        int index = 0;
        int checked = 0;
        for (BlockEntityType<?> type : types) {
            for (Block block : type.getValidBlocks()) {
                BlockPos pos = spot(level, index++);
                level.setBlockAndUpdate(pos, block.defaultBlockState());
                BlockEntity be = level.getBlockEntity(pos);
                check(be != null, "no block entity created for " + block.builtInRegistryHolder().key().location());
                check(be.getType() == type, "wrong block entity type for " + block + ": " + be.getType());
                if (be instanceof IMachineHost host) {
                    check(host.getMachine() != null, "null machine inventory in " + be.getType());
                    check(host.getMachineTitle() != null, "null title in " + be.getType());
                    Player fake = FakePlayerFactory.getMinecraft(level);
                    check(MachineMenu.createServer(0, new Inventory(fake), host) != null,
                            "menu creation failed for " + be.getType());
                }
                clear(level, pos);
                checked++;
            }
        }
        check(checked >= 10, "too few block entities exercised: " + checked);
    }

    static void nbtRoundTrip(ServerLevel level) throws Exception {
        int index = 40;
        int checked = 0;
        for (BlockEntityType<?> type : allBlockEntityTypes()) {
            for (Block block : type.getValidBlocks()) {
                BlockPos pos = spot(level, index++);
                level.setBlockAndUpdate(pos, block.defaultBlockState());
                BlockEntity be = level.getBlockEntity(pos);
                check(be != null, "no block entity for " + block);
                CompoundTag saved = be.saveWithFullMetadata(level.registryAccess());
                BlockEntity restored = type.create(pos, level.getBlockState(pos));
                check(restored != null, "could not recreate block entity for " + block);
                restored.loadWithComponents(saved, level.registryAccess());
                CompoundTag again = restored.saveWithFullMetadata(level.registryAccess());
                check(saved.equals(again), "nbt round trip mismatch for " + block + ": "
                        + diff(saved, again));
                clear(level, pos);
                checked++;
            }
        }
        check(checked >= 10, "too few block entities round tripped: " + checked);
    }

    private static String diff(CompoundTag a, CompoundTag b) {
        StringBuilder sb = new StringBuilder();
        for (String key : a.getAllKeys()) {
            if (!b.contains(key)) {
                sb.append("missing ").append(key).append("; ");
            } else if (!a.get(key).equals(b.get(key))) {
                sb.append("changed ").append(key).append(" ")
                        .append(a.get(key)).append(" != ").append(b.get(key)).append("; ");
            }
        }
        for (String key : b.getAllKeys()) {
            if (!a.contains(key)) {
                sb.append("extra ").append(key).append("; ");
            }
        }
        return sb.length() == 0 ? "(equal but compare failed)" : sb.toString();
    }

    static void lootDrops(ServerLevel level) throws Exception {
        int index = 120;
        ItemStack tool = new ItemStack(Items.NETHERITE_PICKAXE);
        List<Block> ores = List.of(ModBlocks.URANIUM_ORE.get(), ModBlocks.DEEPSLATE_URANIUM_ORE.get(),
                ModBlocks.FLUORITE_ORE.get(), ModBlocks.LEAD_ORE.get(), ModBlocks.SULFUR_ORE.get());
        for (Block block : ores) {
            BlockPos pos = spot(level, index++);
            level.setBlockAndUpdate(pos, block.defaultBlockState());
            List<ItemStack> drops = Block.getDrops(level.getBlockState(pos), level, pos,
                    level.getBlockEntity(pos), null, tool);
            check(!drops.isEmpty(), "no drops for " + block.builtInRegistryHolder().key().location()
                    + " (loot table missing or tool condition wrong)");
            clear(level, pos);
        }

        List<Block> machines = List.of(ModBlocks.STEEL_CASING.get(), ModBlocks.GAS_CENTRIFUGE.get(),
                ModBlocks.STEAM_TURBINE.get(), ModBlocks.ZIRNOX.get());
        for (Block block : machines) {
            BlockPos pos = spot(level, index++);
            level.setBlockAndUpdate(pos, block.defaultBlockState());
            List<ItemStack> drops = Block.getDrops(level.getBlockState(pos), level, pos,
                    level.getBlockEntity(pos), null, tool);
            check(!drops.isEmpty(), "no drops for " + block.builtInRegistryHolder().key().location());
            clear(level, pos);
        }
    }

    static void recipes(ServerLevel level) {
        int ours = 0;
        List<String> emptyResults = new ArrayList<>();
        for (RecipeHolder<?> holder : level.getServer().getRecipeManager().getRecipes()) {
            if (!holder.id().getNamespace().equals(CNT.ID)) {
                continue;
            }
            ours++;
            var recipe = holder.value();
            ItemStack result = recipe.getResultItem(level.registryAccess());
            if (result.isEmpty()) {
                // fluid producing processing recipes legitimately have no item result
                boolean fluidOnly = recipe instanceof com.simibubi.create.content.processing.recipe
                        .ProcessingRecipe<?, ?> processing && processing.getFluidResults().size() > 0;
                if (!fluidOnly) {
                    emptyResults.add(holder.id().toString());
                }
            }
        }
        check(ours >= 80, "only " + ours + " recipes loaded (expected 80+)");
        check(emptyResults.isEmpty(), "recipes with empty result: " + emptyResults);

        // recipe ids contain the folder: data/createnucleartech/recipe/mechanical_crafting/...
        for (String probe : List.of("mechanical_crafting/uranium_fuel_rod", "crafting/steel_casing",
                "crushing/uranium_ore", "mixing/uf6", "blasting/lead_ingot_blasting")) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(CNT.ID, probe);
            check(level.getServer().getRecipeManager().byKey(id).isPresent(), "recipe missing: " + probe);
        }
    }

    static void worldgen(ServerLevel level) {
        var access = level.registryAccess();
        Registry<?> configured = access.registryOrThrow(Registries.CONFIGURED_FEATURE);
        Registry<?> placed = access.registryOrThrow(Registries.PLACED_FEATURE);
        Registry<?> modifiers = access.registryOrThrow(NeoForgeRegistries.Keys.BIOME_MODIFIERS);
        for (String ore : List.of("uranium", "fluorite", "sulfur", "lead")) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(CNT.ID, ore + "_ore");
            check(configured.containsKey(id), "missing configured feature " + id);
            check(placed.containsKey(id), "missing placed feature " + id);
            ResourceLocation modifier =
                    ResourceLocation.fromNamespaceAndPath(CNT.ID, "add_" + ore + "_ore");
            check(modifiers.containsKey(modifier), "missing biome modifier " + modifier);
        }
    }

    static void gasCentrifuge(ServerLevel level) {
        BlockPos pos = spot(level, 200);
        level.setBlockAndUpdate(pos, ModBlocks.GAS_CENTRIFUGE.get().defaultBlockState());
        BlockEntity be = level.getBlockEntity(pos);
        check(be instanceof GasCentrifugeBlockEntity, "gas centrifuge block entity missing");
        GasCentrifugeBlockEntity centrifuge = (GasCentrifugeBlockEntity) be;

        centrifuge.setSpeed(128.0f);
        centrifuge.getMachine().tank(GasCentrifugeBlockEntity.TANK_INPUT)
                .fill(new FluidStack(ModFluids.UF6.still.get(), 4000), IFluidHandler.FluidAction.EXECUTE);

        // A lone block entity has no kinetic network, so drive the processing step directly.
        for (int i = 0; i < 600; i++) {
            centrifuge.process();
        }
        int enriched = centrifuge.getMachine().tank(GasCentrifugeBlockEntity.TANK_ENRICHED).getFluidAmount();
        int depleted = centrifuge.getMachine().tank(GasCentrifugeBlockEntity.TANK_DEPLETED).getFluidAmount();
        int input = centrifuge.getMachine().tank(GasCentrifugeBlockEntity.TANK_INPUT).getFluidAmount();
        check(enriched > 0, "no enriched UF6 produced (input left " + input + ")");
        check(depleted > 0, "no depleted UF6 produced");
        check(input < 4000, "input fluid was not consumed");

        // slow rotation must not process anything
        clear(level, pos);
        BlockPos slow = spot(level, 201);
        level.setBlockAndUpdate(slow, ModBlocks.GAS_CENTRIFUGE.get().defaultBlockState());
        GasCentrifugeBlockEntity idle = (GasCentrifugeBlockEntity) level.getBlockEntity(slow);
        check(idle != null, "gas centrifuge block entity missing (slow)");
        idle.setSpeed(8.0f);
        idle.getMachine().tank(GasCentrifugeBlockEntity.TANK_INPUT)
                .fill(new FluidStack(ModFluids.UF6.still.get(), 1000), IFluidHandler.FluidAction.EXECUTE);
        for (int i = 0; i < 200; i++) {
            idle.process();
        }
        check(idle.getMachine().tank(GasCentrifugeBlockEntity.TANK_ENRICHED).getFluidAmount() == 0,
                "gas centrifuge processed below its minimum RPM");
        clear(level, slow);
    }

    static void kineticCentrifuge(ServerLevel level) {
        BlockPos pos = spot(level, 210);
        level.setBlockAndUpdate(pos, ModBlocks.KINETIC_CENTRIFUGE.get().defaultBlockState());
        BlockEntity be = level.getBlockEntity(pos);
        check(be instanceof KineticCentrifugeBlockEntity, "kinetic centrifuge block entity missing");
        KineticCentrifugeBlockEntity centrifuge = (KineticCentrifugeBlockEntity) be;

        centrifuge.setSpeed(128.0f);
        centrifuge.getMachine().setStack(0, new ItemStack(ModItems.DEPLETED_FUEL_ROD.get(), 2));
        // A lone block entity has no kinetic network, so drive the processing step directly.
        for (int i = 0; i < 600; i++) {
            centrifuge.process();
        }
        int outputs = 0;
        for (int slot = 1; slot < centrifuge.getMachine().items.getSlots(); slot++) {
            outputs += centrifuge.getMachine().getStack(slot).getCount();
        }
        check(outputs > 0, "kinetic centrifuge produced no output");
        check(centrifuge.getMachine().getStack(0).getCount() < 2,
                "kinetic centrifuge did not consume its input");
        clear(level, pos);
    }

    static void steamTurbine(ServerLevel level) {
        BlockPos pos = spot(level, 220);
        level.setBlockAndUpdate(pos, ModBlocks.STEAM_TURBINE.get().defaultBlockState());
        BlockEntity be = level.getBlockEntity(pos);
        check(be instanceof SteamTurbineBlockEntity, "steam turbine block entity missing");
        SteamTurbineBlockEntity turbine = (SteamTurbineBlockEntity) be;

        turbine.getMachine().tank(0).fill(new FluidStack(ModFluids.SUPERHEATED_STEAM.still.get(), 4000),
                IFluidHandler.FluidAction.EXECUTE);
        for (int i = 0; i < 20; i++) {
            turbine.tick();
        }
        check(turbine.getGeneratedSpeed() == SteamTurbineBlockEntity.RPM[2],
                "superheated steam must give " + SteamTurbineBlockEntity.RPM[2] + " RPM, got "
                        + turbine.getGeneratedSpeed());
        check(turbine.calculateAddedStressCapacity() == SteamTurbineBlockEntity.CAPACITY[2],
                "superheated steam capacity mismatch");
        check(turbine.getMachine().tank(0).getFluidAmount() < 4000, "turbine did not consume steam");

        // running dry must drop back to 0 RPM
        turbine.getMachine().tank(0).drain(100000, IFluidHandler.FluidAction.EXECUTE);
        turbine.tick();
        check(turbine.getGeneratedSpeed() == 0.0f, "dry turbine still generates rotation");
        clear(level, pos);
    }

    static void zirnoxSteam(ServerLevel level) {
        BlockPos pos = spot(level, 230);
        level.setBlockAndUpdate(pos, ModBlocks.ZIRNOX.get().defaultBlockState());
        BlockEntity be = level.getBlockEntity(pos);
        check(be instanceof ZirnoxBlockEntity, "zirnox block entity missing");
        ZirnoxBlockEntity reactor = (ZirnoxBlockEntity) be;

        reactor.getMachine().setStack(0, new ItemStack(ModItems.URANIUM_FUEL_ROD.get()));
        reactor.getMachine().tank(0).fill(new FluidStack(Fluids.WATER, 8000), IFluidHandler.FluidAction.EXECUTE);

        for (int i = 0; i < 400; i++) {
            reactor.tick();
        }
        int steam = reactor.getMachine().tank(1).getFluidAmount()
                + reactor.getMachine().tank(2).getFluidAmount()
                + reactor.getMachine().tank(3).getFluidAmount();
        check(steam > 0, "zirnox produced no steam (temperature " + reactor.getTemperature() + ")");
        check(reactor.getTemperature() > 20.0f, "zirnox temperature did not rise");
        clear(level, pos);
    }

    static void chicagoStructure(ServerLevel level) {
        BlockPos pos = spot(level, 240);
        level.setBlockAndUpdate(pos, ModBlocks.CHICAGO_PILE.get().defaultBlockState());
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    level.setBlockAndUpdate(pos.offset(dx, dy, dz),
                            ModBlocks.GRAPHITE_MODERATOR.get().defaultBlockState());
                }
            }
        }
        BlockEntity be = level.getBlockEntity(pos);
        check(be instanceof ChicagoPileControllerBlockEntity, "chicago pile block entity missing");
        ChicagoPileControllerBlockEntity pile = (ChicagoPileControllerBlockEntity) be;

        pile.getMachine().setStack(0, new ItemStack(ModItems.URANIUM_FUEL_ROD.get()));
        pile.getMachine().tank(0).fill(new FluidStack(Fluids.WATER, 8000), IFluidHandler.FluidAction.EXECUTE);
        for (int i = 0; i < 400; i++) {
            pile.tick();
        }
        int steam = pile.getMachine().tank(1).getFluidAmount()
                + pile.getMachine().tank(2).getFluidAmount()
                + pile.getMachine().tank(3).getFluidAmount();
        check(steam > 0, "chicago pile produced no steam while assembled");

        // breaking the moderator shell must stop it
        level.setBlockAndUpdate(pos.offset(1, 0, 0), Blocks.AIR.defaultBlockState());
        for (int i = 0; i < 200; i++) {
            pile.tick();
        }
        check(pile.getTemperature() < 200.0f,
                "chicago pile kept running after the moderator was removed");
        clear(level, pos);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    clear(level, pos.offset(dx, dy, dz));
                }
            }
        }
    }

    static void radiation(ServerLevel level) {
        Player fake = FakePlayerFactory.getMinecraft(level);

        Radiation.set(fake, 0.0f);
        Radiation.add(fake, 250.0f);
        check(Math.abs(Radiation.get(fake) - 250.0f) < 0.01f, "radiation add failed: " + Radiation.get(fake));
        Radiation.remove(fake, 100.0f);
        check(Math.abs(Radiation.get(fake) - 150.0f) < 0.01f, "radiation remove failed");
        Radiation.set(fake, 5000.0f);
        check(Radiation.get(fake) <= Radiation.MAX_DOSE, "radiation must be capped at MAX_DOSE");
        Radiation.set(fake, 0.0f);

        check(Radiation.protection(fake) == 0.0f, "unarmoured player should have no protection");

        Radiation.addField(level, fake.blockPosition(), 5.0f, 5);
        check(Radiation.fieldDose(level, fake.position().add(0.5, 0.5, 0.5)) > 0.0f,
                "radiation field does not reach the player position");
        Radiation.clearAll();

        // schrabidium in the inventory must contribute dose
        fake.getInventory().clearContent();
        float clean = Radiation.inventoryDose(fake);
        fake.getInventory().add(new ItemStack(ModItems.SCHRABIDIUM_INGOT.get(), 4));
        float dirty = Radiation.inventoryDose(fake);
        check(dirty > clean, "schrabidium in the inventory must add radiation (clean=" + clean
                + " dirty=" + dirty + ")");
        fake.getInventory().clearContent();
        Radiation.set(fake, 0.0f);
    }

    static void nukeExplosion(ServerLevel level) {
        BlockPos spawn = level.getSharedSpawnPos();
        BlockPos center = new BlockPos(spawn.getX() + 1500, Math.min(120, level.getMaxBuildHeight() - 20),
                spawn.getZ() + 1500);
        boolean anySolid = false;
        for (int dx = -6; dx <= 6; dx++) {
            for (int dz = -6; dz <= 6; dz++) {
                for (int dy = -6; dy <= 0; dy++) {
                    level.setBlockAndUpdate(center.offset(dx, dy, dz),
                            Blocks.STONE.defaultBlockState());
                }
            }
        }
        anySolid = !level.getBlockState(center).isAir();
        check(anySolid, "could not build a test target for the explosion");

        NuclearExplosion.explode(level, center, NukeStage.CONVENTIONAL);

        int carved = 0;
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = -4; dy <= 0; dy++) {
                    if (level.getBlockState(center.offset(dx, dy, dz)).isAir()) {
                        carved++;
                    }
                }
            }
        }
        check(carved > 0, "explosion carved nothing out of the test target");

        // clean up the remaining shell so repeated runs stay cheap
        for (int dx = -6; dx <= 6; dx++) {
            for (int dz = -6; dz <= 6; dz++) {
                for (int dy = -6; dy <= 0; dy++) {
                    level.setBlockAndUpdate(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
    }

    static String summary(Outcome outcome) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "checks passed: %d/%d", outcome.passes().size(),
                outcome.passes().size() + outcome.failures().size()));
        for (String failure : outcome.failures()) {
            sb.append("\n  FAIL ").append(failure);
        }
        return sb.toString();
    }
}
