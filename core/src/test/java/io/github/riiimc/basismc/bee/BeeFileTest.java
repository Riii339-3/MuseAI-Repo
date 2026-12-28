package io.github.riiimc.basismc.bee;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

/**
 * リモート形式 BEE の切り出し・復号。
 *
 * <p>重要なのは「ファイルを 1 本の CBC ストリームとして復号しない」ことと、
 * `AssetBundleEndByte` が暗号化側の長さであること（Basis の `AssetBundlePart` は
 * 先に暗号化側を切り出してから復号する）。
 */
class BeeFileTest {

    private static final String PASSWORD = "correct horse";

    private static byte[] filled(int value) {
        byte[] out = new byte[16];
        Arrays.fill(out, (byte) value);
        return out;
    }

    private static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] part : parts) {
            total += part.length;
        }
        byte[] out = new byte[total];
        int at = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, out, at, part.length);
            at += part.length;
        }
        return out;
    }

    private static byte[] header(long connectorLength) {
        byte[] header = new byte[8];
        for (int i = 0; i < 8; i++) {
            header[i] = (byte) ((connectorLength >>> (8 * i)) & 0xFF);
        }
        return header;
    }

    /** 3 Section のファイル。Section 1 は AssetBundle + 独立暗号化サイドカー。 */
    private static byte[] sampleFile() throws Exception {
        byte[] payload0 = "BUNDLE-WINDOWS".getBytes(StandardCharsets.UTF_8);
        byte[] bundle1 = "BUNDLE-1".getBytes(StandardCharsets.UTF_8);
        byte[] sidecar1 = "SIDECAR".getBytes(StandardCharsets.UTF_8);
        byte[] payload2 = "BUNDLE-WINDOWS-LATER".getBytes(StandardCharsets.UTF_8);

        byte[] block0 = BeeCipher.encryptForTest(payload0, PASSWORD, filled(1), filled(2));
        byte[] block1Bundle = BeeCipher.encryptForTest(bundle1, PASSWORD, filled(3), filled(4));
        byte[] block1Sidecar = BeeCipher.encryptForTest(sidecar1, PASSWORD, filled(5), filled(6));
        byte[] block1 = concat(block1Bundle, block1Sidecar);
        byte[] block2 = BeeCipher.encryptForTest(payload2, PASSWORD, filled(7), filled(8));

        CRC32 crc = new CRC32();
        crc.update(bundle1, 0, bundle1.length);
        String connector = "{\"Value\":{\"UniqueVersion\":\"v1\",\"BasisBundleGenerated\":["
                + "{\"FormatVersion\":1,\"AssetMode\":\"GameObject\","
                + "\"Platform\":\"StandaloneWindows64\",\"EndByte\":" + block0.length + "},"
                + "{\"FormatVersion\":1,\"AssetMode\":\"GameObject\",\"Platform\":\"Minecraft\","
                + "\"EndByte\":" + block1.length
                + ",\"AssetBundleEndByte\":" + block1Bundle.length
                + ",\"AssetBundleCRC\":" + crc.getValue()
                + ",\"GraphicsStatePayloads\":[{\"GraphicsAPI\":\"Vulkan\","
                + "\"RuntimePlatform\":\"StandaloneWindows64\",\"QualityLevelName\":\"High\","
                + "\"Offset\":" + block1Bundle.length
                + ",\"Length\":" + block1Sidecar.length + ",\"VariantCount\":2}]},"
                + "{\"FormatVersion\":1,\"AssetMode\":\"GameObject\","
                + "\"Platform\":\"StandaloneWindows64\",\"EndByte\":" + block2.length + "}],"
                + "\"MetaData\":{\"BonesCount\":3,\"ContentKind\":\"Avatar\"}}}";
        byte[] connectorBlock = BeeCipher.encryptForTest(
                connector.getBytes(StandardCharsets.UTF_8), PASSWORD, filled(9), filled(10));
        return concat(header(connectorBlock.length), connectorBlock, block0, block1, block2);
    }

    @Test
    void opensConnectorAndDecryptsSectionsIndependently() throws Exception {
        byte[] file = sampleFile();
        BeeFile.Opened opened = BeeFile.openRemote(file, PASSWORD);
        assertTrue(opened.ok());
        assertEquals("v1", opened.connector().uniqueVersion());
        assertEquals(3, opened.connector().sections().size());
        assertEquals(3, opened.layout().sections().length);
        // 末尾 Section の終端がファイル末尾と一致する（全ブロックを隙間なく走査できている）。
        assertEquals(file.length - 1, opened.layout().sections()[2].end());

        // 重複する Platform はダウンロード経路（後勝ち）に合わせる。
        assertEquals(2, BeeFile.selectedIndex(opened, List.of("StandaloneWindows64")));
        assertEquals(1, BeeFile.selectedIndex(opened, List.of("Minecraft")));
        assertEquals(-1, BeeFile.selectedIndex(opened, List.of("Nope")));

        BeeFile.Result first = BeeFile.decryptSection(file, opened, 2, PASSWORD);
        assertTrue(first.ok());
        assertArrayEquals("BUNDLE-WINDOWS-LATER".getBytes(StandardCharsets.UTF_8), first.plain());
    }

    @Test
    void assetBundlePartIsSlicedOnTheCiphertextSideBeforeDecrypting() throws Exception {
        byte[] file = sampleFile();
        BeeFile.Opened opened = BeeFile.openRemote(file, PASSWORD);
        assertTrue(opened.ok());

        BeeConnector.Section section = opened.connector().sections().get(1);
        assertEquals(section.endByte(), opened.layout().sections()[1].length());
        // AssetBundleEndByte は暗号化ブロック長（salt+IV+暗号文）であり、平文長ではない。
        assertTrue(section.assetBundleEndByte() > "BUNDLE-1".length());

        BeeFile.Result result = BeeFile.decryptSection(file, opened, 1, PASSWORD);
        assertTrue(result.ok());
        // サイドカーを含めず、バンドル平文だけが返る。
        assertArrayEquals("BUNDLE-1".getBytes(StandardCharsets.UTF_8), result.plain());

        // 宣言 CRC と平文が一致する。
        CRC32 crc = new CRC32();
        crc.update(result.plain(), 0, result.plain().length);
        assertEquals(crc.getValue(), section.assetBundleCrc());
        assertEquals(BeeFile.OK, BeeFile.verifyAssetBundleCrc(section, result.plain()));
        assertEquals(BeeFile.ERR_CRC,
                BeeFile.verifyAssetBundleCrc(section, "BUNDLE-2".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void graphicsStatePayloadIsSlicedAndDecryptedIndependently() throws Exception {
        byte[] file = sampleFile();
        BeeFile.Opened opened = BeeFile.openRemote(file, PASSWORD);
        assertTrue(opened.ok());

        BeeConnector.Section section = opened.connector().sections().get(1);
        assertEquals(1, section.graphicsStatePayloads().size());
        BeeConnector.GraphicsStatePayload payload = section.graphicsStatePayloads().get(0);
        assertEquals("Vulkan", payload.graphicsApi());
        assertEquals(2, payload.variantCount());
        // オフセットは暗号化 AssetBundle ブロックの直後を示す。
        assertEquals(section.assetBundleEndByte(), payload.offset());

        BeeFile.Result result = BeeFile.decryptGraphicsState(file, opened, 1, payload, PASSWORD);
        assertTrue(result.ok());
        assertArrayEquals("SIDECAR".getBytes(StandardCharsets.UTF_8), result.plain());

        // 選択規則: API とプラットフォームは大小無視、品質名は区別する。
        assertEquals(payload, BeeFile.selectGraphicsStatePayload(
                section, "vulkan", "standalonewindows64", "High"));
        assertEquals(null, BeeFile.selectGraphicsStatePayload(
                section, "Direct3D11", "StandaloneWindows64", "High"));
        assertEquals(null, BeeFile.selectGraphicsStatePayload(
                section, "Vulkan", "StandaloneWindows64", "high"));

        // 空欄の宣言はどの要求にも一致する（上流の TryGetEmbeddedGraphicsStatePart と同じ）。
        BeeConnector.Section wildcard = new BeeConnector.Section(1, "GameObject", "P", 128, 64, 0,
                List.of(new BeeConnector.GraphicsStatePayload("Vulkan", "", "", 64, 64, 0)));
        assertEquals(wildcard.graphicsStatePayloads().get(0), BeeFile.selectGraphicsStatePayload(
                wildcard, "Vulkan", "AnythingPlayer", "Whatever"));
    }

    @Test
    void loadSelectedOpensSelectsAndDecryptsInOneCall() throws Exception {
        byte[] file = sampleFile();

        BeeFile.Loaded loaded = BeeFile.loadSelected(file, PASSWORD, List.of("Minecraft"));
        assertTrue(loaded.ok());
        assertEquals(1, loaded.sectionIndex());
        assertArrayEquals("BUNDLE-1".getBytes(StandardCharsets.UTF_8), loaded.plain());
        // CRC 宣言がある Section は、そのまま検証まで通る。
        assertEquals(BeeFile.OK, BeeFile.verifyAssetBundleCrc(
                loaded.connector().sections().get(loaded.sectionIndex()), loaded.plain()));

        // 選ばれる Section が無い（Generic も無い）場合は ERR_SECTION。
        assertEquals(BeeFile.ERR_SECTION,
                BeeFile.loadSelected(file, PASSWORD, List.of("Nope")).code());
        assertEquals(BeeFile.ERR_CONNECTOR,
                BeeFile.loadSelected(file, "wrong", List.of("Minecraft")).code());
        assertEquals(BeeFile.ERR_FILE,
                BeeFile.loadSelected(null, PASSWORD, List.of("Minecraft")).code());
    }

    @Test
    void rejectsWrongPasswordTruncationAndBadIndexWithoutThrowing() throws Exception {
        byte[] file = sampleFile();
        assertEquals(BeeFile.ERR_CONNECTOR, BeeFile.openRemote(file, "wrong").code());
        assertEquals(BeeFile.ERR_PASSWORD, BeeFile.openRemote(file, "").code());
        assertEquals(BeeFile.ERR_FILE, BeeFile.openRemote(null, PASSWORD).code());
        assertEquals(BeeFile.ERR_FILE, BeeFile.openRemote(new byte[4], PASSWORD).code());

        // 末尾を切ると Section 範囲がファイル長を超える。
        byte[] truncated = Arrays.copyOf(file, file.length - 1);
        assertEquals(BeeFile.ERR_LAYOUT, BeeFile.openRemote(truncated, PASSWORD).code());

        BeeFile.Opened opened = BeeFile.openRemote(file, PASSWORD);
        assertTrue(opened.ok());
        assertEquals(BeeFile.ERR_SECTION, BeeFile.decryptSection(file, opened, 99, PASSWORD).code());
        assertEquals(BeeFile.ERR_SECTION, BeeFile.decryptSection(file, opened, -1, PASSWORD).code());
        assertEquals(BeeFile.ERR_DECRYPT, BeeFile.decryptSection(file, opened, 0, "wrong").code());
        assertEquals(BeeLayout.MESSAGE, BeeFile.decryptSection(file, opened, 99, PASSWORD).message());

        // AssetBundleEndByte が Section より大きい不正な宣言は切り出しで弾く。
        BeeConnector.Section broken = new BeeConnector.Section(1, "GameObject", "P", 48, 1_000, 0, List.of());
        assertEquals(BeeFile.ERR_SECTION,
                BeeFile.decryptSectionBlock(new byte[48], broken, PASSWORD).code());

        // ペイロード範囲が Section を超える宣言も弾く。
        BeeConnector.GraphicsStatePayload outOfRange =
                new BeeConnector.GraphicsStatePayload("Vulkan", "", "", 40, 64, 0);
        assertEquals(BeeFile.ERR_SECTION,
                BeeFile.decryptGraphicsStateBlock(new byte[48], outOfRange, PASSWORD).code());
        assertEquals(BeeFile.ERR_SECTION,
                BeeFile.decryptGraphicsStateBlock(new byte[48], null, PASSWORD).code());
    }
}
