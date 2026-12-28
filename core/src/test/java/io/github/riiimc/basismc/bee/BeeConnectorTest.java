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
        assertEquals(0, first.assetBundleEndByte());
        assertEquals(0, first.assetBundleCrc());
        assertEquals(64, result.meta().bonesCount());
        assertEquals("Avatar", result.meta().contentKind());
        assertEquals(12000, result.meta().trianglesCount());
        assertEquals(7, result.meta().materialCount());
    }

    @Test
    void readsAssetBundleFields() {
        String text = "{\"Value\":{\"BasisBundleGenerated\":[{"
                + "\"Platform\":\"StandaloneWindows64\",\"EndByte\":2048,"
                + "\"AssetBundleEndByte\":1024,\"AssetBundleCRC\":3735928559}]}}";
        BeeConnector.Result result = BeeConnector.read(text.getBytes(StandardCharsets.UTF_8));
        assertTrue(result.ok());
        assertEquals(1024, result.sections().get(0).assetBundleEndByte());
        // CRC は uint。符号付き 32bit には収まらない値も保持できる。
        assertEquals(3735928559L, result.sections().get(0).assetBundleCrc());
    }

    @Test
    void readsGraphicsStatePayloads() {
        String text = "{\"Value\":{\"BasisBundleGenerated\":[{"
                + "\"Platform\":\"StandaloneWindows64\",\"EndByte\":2048,\"AssetBundleEndByte\":1024,"
                + "\"GraphicsStatePayloads\":["
                + "{\"GraphicsAPI\":\"Vulkan\",\"RuntimePlatform\":\"StandaloneWindows64\","
                + "\"QualityLevelName\":\"High\",\"Offset\":1024,\"Length\":512,\"VariantCount\":3},"
                + "{\"GraphicsAPI\":\"Direct3D12\",\"Offset\":1536,\"Length\":512}]}]}}";
        BeeConnector.Result result = BeeConnector.read(text.getBytes(StandardCharsets.UTF_8));
        assertTrue(result.ok());
        List<BeeConnector.GraphicsStatePayload> payloads =
                result.sections().get(0).graphicsStatePayloads();
        assertEquals(2, payloads.size());
        assertEquals("Vulkan", payloads.get(0).graphicsApi());
        assertEquals("StandaloneWindows64", payloads.get(0).runtimePlatform());
        assertEquals("High", payloads.get(0).qualityLevelName());
        assertEquals(1024, payloads.get(0).offset());
        assertEquals(512, payloads.get(0).length());
        assertEquals(3, payloads.get(0).variantCount());
        // 省略された任意項目は null / 0 として扱う。
        assertNull(payloads.get(1).runtimePlatform());
        assertEquals(0, payloads.get(1).variantCount());
        // ペイロードが無い Section は空リスト。
        String bare = "{\"Value\":{\"BasisBundleGenerated\":[{\"Platform\":\"Generic\",\"EndByte\":16}]}}";
        assertTrue(BeeConnector.read(bare.getBytes(StandardCharsets.UTF_8))
                .sections().get(0).graphicsStatePayloads().isEmpty());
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
    void selectsPlatformWithGenericFallback() {
        List<BeeConnector.Section> sections = BeeConnector.read(SAMPLE.getBytes(StandardCharsets.UTF_8)).sections();
        // 完全一致が優先。
        assertEquals("StandaloneWindows64",
                BeeConnector.select(sections, List.of("StandaloneWindows64", "Generic")).platform());
        // 未知の値は一致しないだけ（読み飛ばし）。
        assertEquals("StandaloneWindows64",
                BeeConnector.select(sections, List.of("LinuxPlayer", "StandaloneWindows64")).platform());
        // 一致が無ければ Generic へ（AssetMode は条件にしない）。
        assertEquals("Generic", BeeConnector.select(sections, List.of("Nope")).platform());
        assertNull(BeeConnector.select(List.of(), List.of("Nope")));
        assertNull(BeeConnector.select(null, List.of("Nope")));
    }

    @Test
    void duplicatePlatformSelectsTheLastMatchAndGenericTheFirst() {
        String text = "{\"Value\":{\"BasisBundleGenerated\":["
                + "{\"Platform\":\"StandaloneWindows64\",\"EndByte\":100},"
                + "{\"Platform\":\"StandaloneWindows64\",\"EndByte\":200},"
                + "{\"Platform\":\"Generic\",\"AssetMode\":\"GameObject\",\"EndByte\":300},"
                + "{\"Platform\":\"Generic\",\"AssetMode\":\"GLTF\",\"EndByte\":400}]}}";
        List<BeeConnector.Section> sections =
                BeeConnector.read(text.getBytes(StandardCharsets.UTF_8)).sections();
        // Basis のダウンロード経路は一致しても上書きし続けるため後勝ち。
        assertEquals(200, BeeConnector.select(sections, List.of("StandaloneWindows64")).endByte());
        // Generic 候補はダウンロード経路が最初に見つけたものを保持するため先勝ち。
        assertEquals(300, BeeConnector.select(sections, List.of("Nope")).endByte());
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
        // EndByte = 0 は Basis のダウンロード経路でも拒否される。
        assertEquals(BeeConnector.ERR_FIELD, BeeConnector.read(
                "{\"Value\":{\"BasisBundleGenerated\":[{\"EndByte\":0}]}}".getBytes(StandardCharsets.UTF_8)).code());
        // AssetBundleEndByte は Section 全体を超えられない。
        assertEquals(BeeConnector.ERR_FIELD, BeeConnector.read(
                "{\"Value\":{\"BasisBundleGenerated\":[{\"EndByte\":100,\"AssetBundleEndByte\":101}]}}"
                        .getBytes(StandardCharsets.UTF_8)).code());
        // グラフィックス状態ペイロードの範囲は Section 全体を超えられない。
        assertEquals(BeeConnector.ERR_FIELD, BeeConnector.read((
                "{\"Value\":{\"BasisBundleGenerated\":[{\"EndByte\":100,"
                        + "\"GraphicsStatePayloads\":[{\"Offset\":50,\"Length\":51}]}]}}")
                        .getBytes(StandardCharsets.UTF_8)).code());
        assertEquals(BeeConnector.ERR_FIELD, BeeConnector.read((
                "{\"Value\":{\"BasisBundleGenerated\":[{\"EndByte\":100,"
                        + "\"GraphicsStatePayloads\":[{\"Offset\":-1,\"Length\":10}]}]}}")
                        .getBytes(StandardCharsets.UTF_8)).code());
        // ペイロード一覧は配列でなければならない。
        assertEquals(BeeConnector.ERR_SHAPE, BeeConnector.read((
                "{\"Value\":{\"BasisBundleGenerated\":[{\"EndByte\":100,"
                        + "\"GraphicsStatePayloads\":{}}]}}")
                        .getBytes(StandardCharsets.UTF_8)).code());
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
