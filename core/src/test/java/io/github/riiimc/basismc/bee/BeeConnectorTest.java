package io.github.riiimc.basismc.bee;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Connector の読み取り（Phase 3 / P3-1）。 */
class BeeConnectorTest {

    private static final String SAMPLE = "{\"Value\":{"
            + "\"UniqueVersion\":\"v1\","
            + "\"BasisBundleGenerated\":["
            + "{\"FormatVersion\":1,\"AssetMode\":\"GameObject\",\"Platform\":\"StandaloneWindows64\","
            + "\"EndByte\":1024,\"Password\":\"secret-should-not-be-kept\"},"
            + "{\"FormatVersion\":1,\"AssetMode\":\"GLTF\",\"Platform\":\"Generic\",\"EndByte\":2048},"
            + "{\"FormatVersion\":1,\"AssetMode\":\"Scene\",\"Platform\":\"Minecraft\",\"EndByte\":4096}],"
            + "\"MetaData\":{\"BonesCount\":64,\"ContentKind\":\"Avatar\",\"TrianglesCount\":12000,"
            + "\"MaterialCount\":7}}}";

    @Test
    void readsSectionsAndMeta() {
        BeeConnector.Result result = BeeConnector.read(SAMPLE.getBytes(StandardCharsets.UTF_8));
        assertTrue(result.ok());
        assertEquals("v1", result.uniqueVersion());
        assertEquals(3, result.sections().size());
        BeeConnector.Section first = result.sections().get(0);
        assertEquals(1, first.formatVersion());
        assertEquals("GameObject", first.assetMode());
        assertEquals("StandaloneWindows64", first.platform());
        assertEquals(1024, first.endByte());
        assertEquals(64, result.meta().bonesCount());
        assertEquals("Avatar", result.meta().contentKind());
        assertEquals(12000, result.meta().trianglesCount());
        assertEquals(7, result.meta().materialCount());
    }

    @Test
    void doesNotExposePassword() {
        // Section は Password を持たない（記録も露出もしない）。
        var components = BeeConnector.Section.class.getRecordComponents();
        for (var component : components) {
            assertFalse(component.getName().toLowerCase().contains("password"));
        }
    }

    @Test
    void lastMatchingSectionWins() {
        // Basis の DownloadBEEEx と同じ後勝ち（同じ Platform が複数あれば最後）。
        List<BeeConnector.Section> sections = List.of(
                new BeeConnector.Section(1, "MinecraftAvatar", "StandaloneWindows64", 10),
                new BeeConnector.Section(1, "MinecraftAvatar", "LinuxPlayer", 20),
                new BeeConnector.Section(1, "MinecraftAvatar", "StandaloneWindows64", 30));
        BeeConnector.Section chosen = BeeConnector.select(sections, List.of("StandaloneWindows64"));
        assertEquals(30L, chosen.endByte());
    }

    @Test
    void genericFallbackIgnoresAssetModeAndTakesFirst() {
        // Basis と同じ: Platform == "Generic" の最初の Section。AssetMode は見ない。
        List<BeeConnector.Section> sections = List.of(
                new BeeConnector.Section(1, "Scene", "Generic", 10),
                new BeeConnector.Section(1, "GLTF", "Generic", 20),
                new BeeConnector.Section(1, "GLTF", "Minecraft", 30));
        assertEquals(10L, BeeConnector.select(sections, List.of("StandaloneWindows64")).endByte());
    }

    @Test
    void selectsPlatformWithGenericFallback() {
        List<BeeConnector.Section> sections = BeeConnector.read(SAMPLE.getBytes(StandardCharsets.UTF_8)).sections();
        // 完全一致が優先。
        assertEquals("StandaloneWindows64",
                BeeConnector.select(sections, List.of("StandaloneWindows64", "Generic")).platform());
        // 未知の値は一致しないだけ（読み飛ばし）。
        assertEquals("StandaloneWindows64",
                BeeConnector.select(sections, List.of("LinuxPlayer", "StandaloneWindows64")).platform());
        // 一致が無ければ Generic + GLTF へ。
        assertEquals("Generic", BeeConnector.select(sections, List.of("Nope")).platform());
        assertNull(BeeConnector.select(List.of(), List.of("Nope")));
        assertNull(BeeConnector.select(null, List.of("Nope")));
    }

    @Test
    void rejectsBrokenConnectors() {
        assertEquals(BeeConnector.ERR_SYNTAX, BeeConnector.read("{".getBytes(StandardCharsets.UTF_8)).code());
        assertEquals(BeeConnector.ERR_SYNTAX, BeeConnector.read(null).code());
        assertEquals(BeeConnector.ERR_SHAPE, BeeConnector.read("{}".getBytes(StandardCharsets.UTF_8)).code());
        assertEquals(BeeConnector.ERR_SHAPE,
                BeeConnector.read("{\"Value\":[]}".getBytes(StandardCharsets.UTF_8)).code());
        assertEquals(BeeConnector.ERR_SHAPE,
                BeeConnector.read("{\"Value\":{\"BasisBundleGenerated\":{}}}".getBytes(StandardCharsets.UTF_8)).code());
        // EndByte が無い / 負 / 上限超え
        assertEquals(BeeConnector.ERR_FIELD, BeeConnector.read(
                "{\"Value\":{\"BasisBundleGenerated\":[{\"Platform\":\"A\"}]}}".getBytes(StandardCharsets.UTF_8)).code());
        assertEquals(BeeConnector.ERR_FIELD, BeeConnector.read(
                "{\"Value\":{\"BasisBundleGenerated\":[{\"EndByte\":-5}]}}".getBytes(StandardCharsets.UTF_8)).code());
        // 失敗時は文言が固定。
        assertEquals(BeeLayout.MESSAGE, BeeConnector.read(null).message());
    }

    @Test
    void toleratesMissingOptionalFields() {
        BeeConnector.Result result = BeeConnector.read(
                "{\"Value\":{\"BasisBundleGenerated\":[{\"EndByte\":16}]}}".getBytes(StandardCharsets.UTF_8));
        assertTrue(result.ok());
        assertNull(result.uniqueVersion());
        assertNull(result.meta());
        assertEquals(16, result.sections().get(0).endByte());
        assertNull(result.sections().get(0).platform());
    }
}
