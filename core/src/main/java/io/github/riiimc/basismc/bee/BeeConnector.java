package io.github.riiimc.basismc.bee;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Connector（復号後の平文 JSON）の読み取り（Phase 3 / P3-1）。
 *
 * <p>読むのは Section 表（`BasisBundleGenerated[]`）と `MetaData` に限定する。
 * **`Password` フィールドは読んでも保持しない**（仕様 §3.2 の注意。自動解錠・ログ出力に使わない）。
 * 例外は投げず、失敗はコードで返す。
 */
public final class BeeConnector {

    /** Section の本数の上限。 */
    public static final int MAX_SECTIONS = BeeLayout.MAX_SECTIONS;

    /** 1 Section が持つグラフィックス状態ペイロードの本数の上限（防御）。 */
    public static final int MAX_GRAPHICS_STATE_PAYLOADS = 128;

    public static final int OK = 0;
    /** JSON として読めない。 */
    public static final int ERR_SYNTAX = -1;
    /** `Value` ラッパーや配列の形が違う。 */
    public static final int ERR_SHAPE = -2;
    /** フィールドの型が違う。 */
    public static final int ERR_FIELD = -3;
    /** 本数が多すぎる。 */
    public static final int ERR_COUNT = -4;

    /**
     * Section 1 件（`Password` は持たない）。
     *
     * @param endByte 暗号化後の Section 全体の長さ（Basis の `EndByte`）
     * @param assetBundleEndByte 暗号化された AssetBundle ブロックの長さ（Section 先頭からの長さ）。
     *        `0` の場合は Section 全体が AssetBundle。後続のグラフィックス状態ペイロードは
     *        独立に暗号化されてこの長さの後ろに付く（Basis の `AssetBundlePart` は
     *        暗号化側の先頭部分を切り出してから復号する）
     * @param assetBundleCrc 宣言された CRC32（uint）。`0` は「宣言なし」
     * @param graphicsStatePayloads PSO プリウォーム用サイドカー（暗号化側の位置）。無ければ空
     */
    public record Section(int formatVersion, String assetMode, String platform, long endByte,
            long assetBundleEndByte, long assetBundleCrc,
            List<GraphicsStatePayload> graphicsStatePayloads) {
        public Section {
            graphicsStatePayloads = graphicsStatePayloads == null
                    ? List.of() : List.copyOf(graphicsStatePayloads);
        }
    }

    /**
     * グラフィックス状態ペイロード 1 件（Basis の `BasisGraphicsStatePayload`）。
     *
     * <p>`offset` / `length` は暗号化された Section 先頭からの位置であり、ペイロード本体も
     * 独立に暗号化されている（長さは暗号化後）。Minecraft では Unity 向け PSO として
     * 利用しないが、AssetBundle 部分と切り分けて復号できるよう保持する。
     */
    public record GraphicsStatePayload(String graphicsApi, String runtimePlatform,
            String qualityLevelName, long offset, long length, int variantCount) {
    }

    /** `MetaData` のうち必要な項目だけ。 */
    public record Meta(int bonesCount, String contentKind, int trianglesCount, int materialCount) {
    }

    /** 読み取り結果。 */
    public record Result(int code, String uniqueVersion, List<Section> sections, Meta meta) {
        public boolean ok() {
            return code == OK;
        }

        public String message() {
            return code == OK ? null : BeeLayout.MESSAGE;
        }
    }

    private BeeConnector() {
    }

    /** Connector 平文（UTF-8 JSON）を読む。 */
    public static Result read(byte[] utf8) {
        Json.Result json = Json.parse(utf8);
        if (!json.ok()) {
            return fail(ERR_SYNTAX);
        }
        if (!(json.value() instanceof Map<?, ?> root)) {
            return fail(ERR_SHAPE);
        }
        Object value = root.get("Value");
        if (!(value instanceof Map<?, ?> connector)) {
            return fail(ERR_SHAPE);
        }
        String uniqueVersion = connector.get("UniqueVersion") instanceof String text ? text : null;

        List<Section> sections = new ArrayList<>();
        Object generated = connector.get("BasisBundleGenerated");
        if (generated != null) {
            if (!(generated instanceof List<?> list)) {
                return fail(ERR_SHAPE);
            }
            if (list.size() > MAX_SECTIONS) {
                return fail(ERR_COUNT);
            }
            for (Object entry : list) {
                if (!(entry instanceof Map<?, ?> map)) {
                    return fail(ERR_SHAPE);
                }
                int formatVersion = intField(map, "FormatVersion", 0);
                long endByte = longField(map, "EndByte", -1L);
                // Basis の DownloadBEEEx は EndByte <= 0 を拒否する。
                if (endByte <= 0L || endByte > BeeLayout.MAX_SECTION_BYTES) {
                    return fail(ERR_FIELD);
                }
                long assetBundleEndByte = longField(map, "AssetBundleEndByte", 0L);
                if (assetBundleEndByte < 0L || assetBundleEndByte > endByte) {
                    return fail(ERR_FIELD);
                }
                long assetBundleCrc = longField(map, "AssetBundleCRC", 0L);
                if (assetBundleCrc < 0L || assetBundleCrc > 0xFFFF_FFFFL) {
                    return fail(ERR_FIELD);
                }
                List<GraphicsStatePayload> payloads = List.of();
                Object payloadEntries = map.get("GraphicsStatePayloads");
                if (payloadEntries != null) {
                    if (!(payloadEntries instanceof List<?> payloadList)) {
                        return fail(ERR_SHAPE);
                    }
                    if (payloadList.size() > MAX_GRAPHICS_STATE_PAYLOADS) {
                        return fail(ERR_COUNT);
                    }
                    List<GraphicsStatePayload> parsed = new ArrayList<>();
                    for (Object payloadEntry : payloadList) {
                        if (!(payloadEntry instanceof Map<?, ?> payloadMap)) {
                            return fail(ERR_SHAPE);
                        }
                        long offset = longField(payloadMap, "Offset", -1L);
                        long length = longField(payloadMap, "Length", -1L);
                        if (offset < 0L || length <= 0L || offset > endByte
                                || length > endByte - offset) {
                            return fail(ERR_FIELD);
                        }
                        parsed.add(new GraphicsStatePayload(
                                stringField(payloadMap, "GraphicsAPI"),
                                stringField(payloadMap, "RuntimePlatform"),
                                stringField(payloadMap, "QualityLevelName"),
                                offset, length, intField(payloadMap, "VariantCount", 0)));
                    }
                    payloads = Collections.unmodifiableList(parsed);
                }
                sections.add(new Section(formatVersion,
                        stringField(map, "AssetMode"),
                        stringField(map, "Platform"),
                        endByte,
                        assetBundleEndByte,
                        assetBundleCrc,
                        payloads));
            }
        }

        Meta meta = null;
        if (connector.get("MetaData") instanceof Map<?, ?> metaMap) {
            meta = new Meta(intField(metaMap, "BonesCount", 0), stringField(metaMap, "ContentKind"),
                    intField(metaMap, "TrianglesCount", 0), intField(metaMap, "MaterialCount", 0));
        }
        return new Result(OK, uniqueVersion, Collections.unmodifiableList(sections), meta);
    }

    /**
     * プラットフォーム選択（仕様 §3.3）。
     *
     * <p>要求名の優先順位で完全一致を探し、無ければ `Platform == "Generic"`
     * （Basis の `IsGenericBundle` は大小無視で `Generic` を見るだけ。`AssetMode` は条件にしない）
     * へ落とす。Generic はダウンロード経路が「最初に見つけた候補を保持する」ため先勝ちにする。
     * 未知の `Platform` は単に一致しないものとして扱う。
     *
     * <p>同一名が複数ある場合は<b>最後の一致</b>を採る。Basis のダウンロード経路
     * （`BasisIOManagement.DownloadBEEEx`）は一致しても走査を続け、後勝ちで上書きするため、
     * そちらに合わせる（Rust 側 `entry_index` と同じ規則）。
     * なお上流の `GetPlatform` は先勝ちであり、Basis 内部で規則が食い違うことは
     * `docs/reference/bee-format.md` §4 に記録してある。
     */
    public static Section select(List<Section> sections, List<String> platformNames) {
        if (sections == null || platformNames == null) {
            return null;
        }
        for (String name : platformNames) {
            Section found = null;
            for (Section section : sections) {
                if (section != null && name != null && name.equals(section.platform())) {
                    found = section;
                }
            }
            if (found != null) {
                return found;
            }
        }
        for (Section section : sections) {
            if (section != null && "Generic".equalsIgnoreCase(section.platform())) {
                return section;
            }
        }
        return null;
    }

    private static String stringField(Map<?, ?> map, String key) {
        Object value = map.get(key);
        return value instanceof String text ? text : null;
    }

    private static int intField(Map<?, ?> map, String key, int fallback) {
        Object value = map.get(key);
        return value instanceof Double number ? (int) Math.round(number) : fallback;
    }

    private static long longField(Map<?, ?> map, String key, long fallback) {
        Object value = map.get(key);
        return value instanceof Double number ? Math.round(number) : fallback;
    }

    private static Result fail(int code) {
        return new Result(code, null, List.of(), null);
    }
}
