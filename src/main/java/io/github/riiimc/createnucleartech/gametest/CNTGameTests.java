package io.github.riiimc.createnucleartech.gametest;

import io.github.riiimc.createnucleartech.CNT;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Vanilla game tests ({@code ./gradlew runGameTestServer}).
 *
 * <p>The heavy lifting lives in {@link CNTChecks}; these tests only split it into a few steps so the
 * report says which subsystem broke. All of them use the empty template from
 * {@code data/createnucleartech/structure/} and build their fixtures with absolute positions.
 */
@EventBusSubscriber(modid = CNT.ID, bus = EventBusSubscriber.Bus.MOD)
// without this NeoForge prefixes the template with the class name (cntgametests.cnt_empty)
@PrefixGameTestTemplate(false)
public final class CNTGameTests {

    private static final String TEMPLATE = "cnt_empty";
    private static final int TIMEOUT = 400;

    private CNTGameTests() {
    }

    @SubscribeEvent
    public static void register(RegisterGameTestsEvent event) {
        event.register(CNTGameTests.class);
    }

    @GameTest(template = TEMPLATE, templateNamespace = CNT.ID, timeoutTicks = TIMEOUT)
    public static void registries(GameTestHelper helper) {
        try {
            CNTChecks.blockItems();
            CNTChecks.fluidSets();
            CNTChecks.processTables();
            helper.succeed();
        } catch (Throwable t) {
            helper.fail("registries: " + t);
        }
    }

    @GameTest(template = TEMPLATE, templateNamespace = CNT.ID, timeoutTicks = TIMEOUT)
    public static void blockEntities(GameTestHelper helper) {
        try {
            CNTChecks.blockEntities(helper.getLevel());
            CNTChecks.nbtRoundTrip(helper.getLevel());
            helper.succeed();
        } catch (Throwable t) {
            helper.fail("blockEntities: " + t);
        }
    }

    @GameTest(template = TEMPLATE, templateNamespace = CNT.ID, timeoutTicks = TIMEOUT)
    public static void dataResources(GameTestHelper helper) {
        try {
            CNTChecks.recipes(helper.getLevel());
            CNTChecks.worldgen(helper.getLevel());
            CNTChecks.lootDrops(helper.getLevel());
            helper.succeed();
        } catch (Throwable t) {
            helper.fail("dataResources: " + t);
        }
    }

    @GameTest(template = TEMPLATE, templateNamespace = CNT.ID, timeoutTicks = TIMEOUT)
    public static void processing(GameTestHelper helper) {
        try {
            CNTChecks.gasCentrifuge(helper.getLevel());
            CNTChecks.kineticCentrifuge(helper.getLevel());
            CNTChecks.steamTurbine(helper.getLevel());
            helper.succeed();
        } catch (Throwable t) {
            helper.fail("processing: " + t);
        }
    }

    @GameTest(template = TEMPLATE, templateNamespace = CNT.ID, timeoutTicks = TIMEOUT)
    public static void reactors(GameTestHelper helper) {
        try {
            CNTChecks.zirnoxSteam(helper.getLevel());
            CNTChecks.chicagoStructure(helper.getLevel());
            helper.succeed();
        } catch (Throwable t) {
            helper.fail("reactors: " + t);
        }
    }

    @GameTest(template = TEMPLATE, templateNamespace = CNT.ID, timeoutTicks = TIMEOUT)
    public static void radiationAndOrdnance(GameTestHelper helper) {
        try {
            CNTChecks.radiation(helper.getLevel());
            CNTChecks.nukeExplosion(helper.getLevel());
            helper.succeed();
        } catch (Throwable t) {
            helper.fail("radiationAndOrdnance: " + t);
        }
    }
}
