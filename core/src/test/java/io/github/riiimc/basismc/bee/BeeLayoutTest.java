package io.github.riiimc.basismc.bee;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** BEE のレイアウト計算（Phase 3 / P3-1）。ネイティブ不要。 */
class BeeLayoutTest {

    private static byte[] remoteHeader(long connectorLength) {
        byte[] header = new byte[8];
        for (int i = 0; i < 8; i++) {
            header[i] = (byte) ((connectorLength >>> (8 * i)) & 0xFF);
        }
        return header;
    }

    private static byte[] diskHeader(int connectorLength) {
        return new byte[] {(byte) (connectorLength & 0xFF), (byte) ((connectorLength >>> 8) & 0xFF),
                (byte) ((connectorLength >>> 16) & 0xFF), (byte) ((connectorLength >>> 24) & 0xFF)};
    }

    @Test
    void remoteLayoutFollowsTheSpec() {
        byte[] header = remoteHeader(100);
        // Connector は 8..107。Section は 108 から。長さ 10 と 20。
        BeeLayout.Result result = BeeLayout.readRemote(header, 200, new long[] {10, 20});
        assertTrue(result.ok());
        assertEquals(100, result.connectorLength());
        assertEquals(8, result.connectorStart());
        assertEquals(107, result.connectorEnd());
        assertEquals(2, result.sections().length);
        assertEquals(108, result.sections()[0].start());
        assertEquals(117, result.sections()[0].end());
        assertEquals(118, result.sections()[1].start());
        assertEquals(137, result.sections()[1].end());
        assertEquals(10, result.sections()[0].length());
        assertNull(result.message());
    }

    @Test
    void diskCacheUsesFourByteHeader() {
        BeeLayout.Result result = BeeLayout.readDisk(diskHeader(50), 100, new long[] {5});
        assertTrue(result.ok());
        assertEquals(50, result.connectorLength());
        assertEquals(4, result.connectorStart());
        assertEquals(53, result.connectorEnd());
        assertEquals(54, result.sections()[0].start());
        assertEquals(58, result.sections()[0].end());
    }

    @Test
    void noSectionsIsAllowed() {
        BeeLayout.Result result = BeeLayout.readRemote(remoteHeader(10), 18, null);
        assertTrue(result.ok());
        assertEquals(0, result.sections().length);
        assertTrue(BeeLayout.readRemote(remoteHeader(10), 18, new long[0]).ok());
    }

    @Test
    void longSectionLengthsBeyondIntRangeAreHandled() {
        // EndByte の上限は 4 GiB。int[] では表現できない長さも long[] で扱える。
        BeeLayout.Result result = BeeLayout.readRemote(
                remoteHeader(100), 10_000_000_000L, new long[] {3_000_000_000L});
        assertTrue(result.ok());
        assertEquals(3_000_000_000L, result.sections()[0].length());
        assertEquals(108L + 3_000_000_000L - 1, result.sections()[0].end());

        // 0 長は不正（Basis の DownloadBEEEx と同じ）。
        assertEquals(BeeLayout.ERR_SECTION, BeeLayout.readRemote(
                remoteHeader(100), 200, new long[] {0}).code());
        assertEquals(BeeLayout.ERR_SECTION, BeeLayout.readRemote(
                remoteHeader(100), 200, new long[] {0}).code());
        // 上限（4 GiB）超え。
        assertEquals(BeeLayout.ERR_SECTION, BeeLayout.readRemote(
                remoteHeader(100), 10_000_000_000L, new long[] {BeeLayout.MAX_SECTION_BYTES + 1}).code());
    }

    @Test
    void rejectsBrokenInputsWithoutThrowing() {
        // ヘッダが短い
        assertEquals(BeeLayout.ERR_SHORT, BeeLayout.readRemote(new byte[7], 100, null).code());
        assertEquals(BeeLayout.ERR_SHORT, BeeLayout.readRemote(null, 100, null).code());
        // Connector 長が 0 / 負（全ビット 1）/ 上限超え
        assertEquals(BeeLayout.ERR_CONNECTOR, BeeLayout.readRemote(remoteHeader(0), 100, null).code());
        assertEquals(BeeLayout.ERR_CONNECTOR, BeeLayout.readRemote(new byte[] {-1, -1, -1, -1, -1, -1, -1, -1}, 100, null).code());
        assertEquals(BeeLayout.ERR_CONNECTOR,
                BeeLayout.readRemote(remoteHeader(BeeLayout.MAX_CONNECTOR_BYTES + 1), 100_000_000, null).code());
        // Connector がファイルより長い
        assertEquals(BeeLayout.ERR_CONNECTOR, BeeLayout.readRemote(remoteHeader(100), 50, null).code());
        // Section 長が負 / 上限超え
        assertEquals(BeeLayout.ERR_SECTION, BeeLayout.readRemote(remoteHeader(100), 200, new long[] {-1}).code());
        // Section がファイル長を超える
        // Connector 100 → 108..117 が Section。ファイルが 110 バイトなら足りない。
        assertEquals(BeeLayout.ERR_RANGE, BeeLayout.readRemote(remoteHeader(100), 110, new long[] {10}).code());
        // 117 まで入っていれば通る（境界）。
        assertTrue(BeeLayout.readRemote(remoteHeader(100), 118, new long[] {10}).ok());
        // ファイル長がヘッダ未満
        assertEquals(BeeLayout.ERR_RANGE, BeeLayout.readRemote(remoteHeader(1), 4, null).code());
        // 件数が多すぎる
        assertEquals(BeeLayout.ERR_COUNT,
                BeeLayout.readRemote(remoteHeader(100), 10_000_000_000L, new long[5000]).code());
        // 失敗時は文言が固定で、値は無効
        BeeLayout.Result failed = BeeLayout.readRemote(new byte[7], 100, null);
        assertFalse(failed.ok());
        assertEquals(BeeLayout.MESSAGE, failed.message());
        assertEquals(-1, failed.connectorLength());
    }
}
