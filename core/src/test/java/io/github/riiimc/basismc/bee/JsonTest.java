package io.github.riiimc.basismc.bee;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 厳格な小さな JSON パーサ（Phase 3 / P3-1）。 */
class JsonTest {

    @Test
    @SuppressWarnings("unchecked")
    void readsConnectorShapedJson() {
        String text = "{\"Value\":{\"UniqueVersion\":\"abc\",\"BasisBundleGenerated\":["
                + "{\"Platform\":\"StandaloneWindows64\",\"EndByte\":1024,\"IsEncrypted\":true},"
                + "{\"Platform\":\"Generic\",\"EndByte\":2048,\"AssetMode\":\"GLTF\",\"Note\":null}],"
                + "\"MetaData\":{\"BonesCount\":64,\"ContentKind\":\"Avatar\"}}}";
        Json.Result result = Json.parse(text);
        assertTrue(result.ok());
        Map<String, Object> root = (Map<String, Object>) result.value();
        Map<String, Object> value = (Map<String, Object>) root.get("Value");
        assertEquals("abc", value.get("UniqueVersion"));
        List<Object> sections = (List<Object>) value.get("BasisBundleGenerated");
        assertEquals(2, sections.size());
        Map<String, Object> first = (Map<String, Object>) sections.get(0);
        assertEquals("StandaloneWindows64", first.get("Platform"));
        assertEquals(1024.0, (Double) first.get("EndByte"), 0.0);
        assertEquals(Boolean.TRUE, first.get("IsEncrypted"));
        Map<String, Object> second = (Map<String, Object>) sections.get(1);
        assertNull(second.get("Note"));
        Map<String, Object> meta = (Map<String, Object>) value.get("MetaData");
        assertEquals(64.0, (Double) meta.get("BonesCount"), 0.0);
    }

    @Test
    void handlesEscapesAndUtf8Bytes() {
        Json.Result result = Json.parse("{\"a\":\"\\u3053\\u3093\\u306b\\u3061\\u306f\\n\\\"x\\\"\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(result.ok());
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) result.value();
        assertEquals("こんにちは\n\"x\"", map.get("a"));
    }

    @Test
    void acceptsNumbersAndEmptyContainers() {
        for (String text : new String[] {"0", "-1.5", "1e3", "1E-3", "[]", "{}", "true", "false", "null",
                "{\"a\":-0.25}"}) {
            assertTrue(Json.parse(text).ok(), text);
        }
    }

    @Test
    void rejectsMalformedInput() {
        for (String text : new String[] {"", "{", "}", "[1,]", "{\"a\"}", "{\"a\":}", "{\"a\" 1}",
                "tru", "nul", "\"unterminated", "{\"a\":01}", "{\"a\":1,}", "01", "+", ".", "1.", "{,}"}) {
            assertEquals(Json.ERR_SYNTAX, Json.parse(text).code(), text);
        }
        assertEquals(Json.ERR_SYNTAX, Json.parse((String) null).code());
        assertEquals(Json.ERR_SYNTAX, Json.parse((byte[]) null).code());
    }

    @Test
    void acceptsLongEmbeddedStrings() {
        // 実 Connector のサムネイル等の埋め込みは 1 MiB を超える。入力上限で抑えるため拒否しない。
        String embedded = "a".repeat((1 << 20) + 1);
        Json.Result result = Json.parse("{\"ImageBase64\":\"" + embedded + "\"}");
        assertTrue(result.ok());
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) result.value();
        assertEquals(embedded.length(), ((String) map.get("ImageBase64")).length());
    }

    @Test
    void rejectsDeepNesting() {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < Json.MAX_DEPTH + 2; i++) {
            builder.append('[');
        }
        for (int i = 0; i < Json.MAX_DEPTH + 2; i++) {
            builder.append(']');
        }
        assertEquals(Json.ERR_TOO_DEEP, Json.parse(builder.toString()).code());
        // 文言は固定。
        assertEquals(BeeLayout.MESSAGE, Json.parse("{" ).message());
    }
}
