package io.github.riiimc.basismc.bee;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class BeeMessagesTest {

    @Test
    void publicErrorIsSingleSentence() {
        String message = BeeMessages.PUBLIC_ERROR;
        assertFalse(message.isBlank());
        assertTrue(message.endsWith("。"), message);
    }

    @Test
    void publicErrorDoesNotHintAtCause() {
        String message = BeeMessages.PUBLIC_ERROR;
        // 失敗の種類（パスワード違い・パディング・長さ）を推測させる語を含めない
        for (String hint : new String[] {"パスワード", "パディング", "長さ", "鍵", "CRC", "署名"}) {
            assertFalse(message.contains(hint), "文言に手掛かりが含まれています: " + hint);
        }
    }
}
