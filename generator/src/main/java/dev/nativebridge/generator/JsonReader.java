package dev.nativebridge.generator;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pull parser for JSON that is too large for memory: Clang describes a whole translation unit in
 * hundreds of megabytes, of which a few kilobytes matter. Skipping is therefore the fast path.
 */
final class JsonReader {
    private final InputStream in;
    private final byte[] buffer = new byte[1 << 16];
    private int position;
    private int limit;

    JsonReader(InputStream in) {
        this.in = in;
    }

    /** Next byte without consuming it, or -1 at the end. */
    private int peekByte() throws IOException {
        if (position == limit) {
            limit = in.read(buffer);
            position = 0;
            if (limit <= 0) {
                limit = 0;
                return -1;
            }
        }
        return buffer[position];
    }

    private int next() throws IOException {
        int b = peekByte();
        if (b == -1 && position == limit) {
            throw new EOFException("JSON ends early");
        }
        position++;
        return b;
    }

    /** Next byte that is not white space, not consumed. */
    private int peekToken() throws IOException {
        for (;;) {
            int b = peekByte();
            if (b != ' ' && b != '\n' && b != '\r' && b != '\t') {
                return b;
            }
            position++;
        }
    }

    private void expect(char c) throws IOException {
        int b = peekToken();
        if (b != c) {
            throw new IOException("expected '" + c + "' but found '" + (char) b + "' in JSON");
        }
        position++;
    }

    /** Moves to the next top level object, over any text before it. False at the end of the input. */
    boolean nextDocument() throws IOException {
        for (;;) {
            int b = peekToken();
            if (b == '{') {
                return true;
            }
            if (b == -1 && position == limit) {
                return false;
            }
            while (peekByte() != '\n' && limit != 0) { // a line like "Dumping name:"
                position++;
            }
        }
    }

    void beginObject() throws IOException {
        expect('{');
    }

    /** Name of the next member, whose value must then be read or skipped. Null after the last one. */
    String nextName() throws IOException {
        int b = peekToken();
        if (b == ',') {
            position++;
            b = peekToken();
        }
        if (b == '}') {
            position++;
            return null;
        }
        String name = string();
        expect(':');
        return name;
    }

    void beginArray() throws IOException {
        expect('[');
    }

    /** Whether another element follows, which must then be read or skipped. */
    boolean nextElement() throws IOException {
        int b = peekToken();
        if (b == ',') {
            position++;
            b = peekToken();
        }
        if (b == ']') {
            position++;
            return false;
        }
        return true;
    }

    /** Reads any value as Map, List, String, Boolean, Long, Double or null. */
    Object value() throws IOException {
        switch (peekToken()) {
            case '{':
                Map<String, Object> object = new LinkedHashMap<>();
                beginObject();
                for (String name = nextName(); name != null; name = nextName()) {
                    object.put(name, value());
                }
                return object;
            case '[':
                List<Object> array = new ArrayList<>();
                beginArray();
                while (nextElement()) {
                    array.add(value());
                }
                return array;
            case '"':
                return string();
            default:
                return literal();
        }
    }

    private Object literal() throws IOException {
        StringBuilder text = new StringBuilder();
        for (int b = peekToken(); Character.isLetterOrDigit(b) || b == '-' || b == '+' || b == '.'; b = peekByte()) {
            text.append((char) b);
            position++;
        }
        switch (text.toString()) {
            case "true":
                return true;
            case "false":
                return false;
            case "null":
                return null;
            default:
                try {
                    return Long.valueOf(text.toString());
                } catch (NumberFormatException e) {
                    try {
                        return Double.valueOf(text.toString());
                    } catch (NumberFormatException e2) {
                        throw new IOException("unexpected '" + text + "' in JSON", e2);
                    }
                }
        }
    }

    private String string() throws IOException {
        expect('"');
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int b = next(); b != '"'; b = next()) {
            if (b != '\\') {
                out.write(b);
                continue;
            }
            b = next();
            switch (b) {
                case 'n': out.write('\n'); break;
                case 't': out.write('\t'); break;
                case 'r': out.write('\r'); break;
                case 'b': out.write('\b'); break;
                case 'f': out.write('\f'); break;
                case 'u':
                    char c = unicode();
                    String text = String.valueOf(c);
                    if (Character.isHighSurrogate(c)) {
                        next(); // backslash
                        next(); // u
                        text += unicode();
                    }
                    out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
                    break;
                default: out.write(b);
            }
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private char unicode() throws IOException {
        int code = 0;
        for (int i = 0; i < 4; i++) {
            code = code * 16 + Character.digit(next(), 16);
        }
        return (char) code;
    }

    void skipValue() throws IOException {
        int first = peekToken();
        if (first == '"') {
            position++;
            skipString();
        } else if (first == '{' || first == '[') {
            int depth = 0;
            do {
                int b = next();
                if (b == '"') {
                    skipString();
                } else if (b == '{' || b == '[') {
                    depth++;
                } else if (b == '}' || b == ']') {
                    depth--;
                }
            } while (depth > 0);
        } else {
            literal();
        }
    }

    private void skipString() throws IOException {
        for (int b = next(); b != '"'; b = next()) {
            if (b == '\\') {
                next();
            }
        }
    }
}
