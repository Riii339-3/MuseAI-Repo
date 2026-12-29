package io.github.riiimc.basismc.avatar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AvatarSourceTest {

    @Test
    void acceptsAbsolutePath() {
        AvatarSource.Result r = AvatarSource.parse("/home/user/models/avatar.bee");
        assertTrue(r.ok());
        assertEquals(AvatarSource.Kind.FILE, r.source().kind());
        assertEquals("/home/user/models/avatar.bee", r.source().value());
    }

    @Test
    void rejectsRelativePath() {
        assertEquals(AvatarSource.ERR_NOT_ABSOLUTE, AvatarSource.parse("models/avatar.bee").code());
        assertEquals(AvatarSource.ERR_NOT_ABSOLUTE, AvatarSource.parse("../avatar.bee").code());
    }

    @Test
    void acceptsHttpsRawLink() {
        AvatarSource.Result r = AvatarSource.parse("https://example.com/raw/avatar.bee?x=1");
        assertTrue(r.ok());
        assertEquals(AvatarSource.Kind.URL, r.source().kind());
    }

    @Test
    void rejectsPlainHttp() {
        assertEquals(AvatarSource.ERR_NOT_HTTPS, AvatarSource.parse("http://example.com/a.bee").code());
        assertEquals(AvatarSource.ERR_NOT_HTTPS, AvatarSource.parse("ftp://example.com/a.bee").code());
    }

    @Test
    void rejectsUserInfo() {
        assertEquals(AvatarSource.ERR_USERINFO,
                AvatarSource.parse("https://user:pass@example.com/a.bee").code());
        assertEquals(AvatarSource.ERR_USERINFO,
                AvatarSource.parse("https://user@example.com/a.bee").code());
    }

    @Test
    void rejectsEmptyHostAndBlank() {
        assertEquals(AvatarSource.ERR_HOST, AvatarSource.parse("https:///a.bee").code());
        assertEquals(AvatarSource.ERR_EMPTY, AvatarSource.parse("   ").code());
        assertEquals(AvatarSource.ERR_EMPTY, AvatarSource.parse(null).code());
    }

    @Test
    void rejectsControlCharactersAndLength() {
        assertEquals(AvatarSource.ERR_CONTROL, AvatarSource.parse("/tmp/a\u0000.bee").code());
        assertEquals(AvatarSource.ERR_CONTROL, AvatarSource.parse("/tmp/a\n.bee").code());
        String longPath = "/" + "a".repeat(AvatarSource.MAX_INPUT_CHARS);
        assertEquals(AvatarSource.ERR_TOO_LONG, AvatarSource.parse(longPath).code());
    }

    @Test
    void labelAndToStringDoNotLeakLocationOrUrl() {
        AvatarSource file = AvatarSource.parse("/home/secretuser/private/avatar.bee").source();
        assertNotNull(file);
        assertFalse(file.label().contains("secretuser"));
        assertFalse(file.toString().contains("secretuser"));
        assertTrue(file.label().contains("avatar.bee"));

        AvatarSource url = AvatarSource.parse("https://files.example.org/x/very-secret-token-123.bee").source();
        assertNotNull(url);
        assertFalse(url.label().contains("very-secret-token"));
        assertFalse(url.toString().contains("very-secret-token"));
        assertTrue(url.label().startsWith("URL: https://files.example.org/"));
    }

    @Test
    void equalityUsesValue() {
        AvatarSource a = AvatarSource.parse("/tmp/a.bee").source();
        AvatarSource b = AvatarSource.parse("/tmp/./a.bee").source();
        assertEquals(a, b);
        assertNull(AvatarSource.parse("nope").source());
    }
}
