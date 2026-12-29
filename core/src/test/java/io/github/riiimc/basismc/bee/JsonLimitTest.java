package io.github.riiimc.basismc.bee;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class JsonLimitTest {

    @Test
    void defaultStringLimitRejectsLargeString() {
        byte[] json = ("{\"blob\":\"" + "x".repeat((1 << 20) + 16) + "\"}").getBytes(StandardCharsets.UTF_8);
        assertEquals(Json.ERR_TOO_LONG, Json.parse(json).code());
    }

    @Test
    void inputLimitedStringAcceptsConnectorSizedString() {
        byte[] json = ("{\"blob\":\"" + "x".repeat((1 << 20) + 16) + "\"}").getBytes(StandardCharsets.UTF_8);
        assertTrue(Json.parse(json, Json.MAX_INPUT_BYTES).ok());
    }
}
