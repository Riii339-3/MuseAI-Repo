package io.github.riiimc.basismc.bee;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * BEE の Connector（UTF-8 JSON）を読むための<b>厳格な小さなパーサ</b>（Phase 3 / P3-1）。
 *
 * <p>`core` は実行時依存ゼロを保つため、必要な範囲だけを自前で読む。
 * 値は {@code Map<String,Object>} / {@code List<Object>} / {@code String} / {@code Double} /
 * {@code Boolean} / {@code null} に落とす。
 *
 * <p><b>例外を投げない</b>（コードで返す）。深さ・文字列長・入力長に上限を置く。
 */
public final class Json {

    public static final int MAX_DEPTH = 32;
    public static final int MAX_STRING_BYTES = 1 << 20;
    public static final int MAX_INPUT_BYTES = 64 * 1024 * 1024;

    public static final int OK = 0;
    public static final int ERR_SYNTAX = -1;
    public static final int ERR_TOO_DEEP = -2;
    public static final int ERR_TOO_LONG = -3;

    /** 読み取り結果。 */
    public record Result(int code, Object value) {
        public boolean ok() {
            return code == OK;
        }

        public String message() {
            return code == OK ? null : BeeLayout.MESSAGE;
        }
    }

    private Json() {
    }

    /** UTF-8 のバイト列を読む（文字列の上限は {@link #MAX_STRING_BYTES}）。 */
    public static Result parse(byte[] utf8) {
        return parse(utf8, MAX_STRING_BYTES);
    }

    /**
     * UTF-8 のバイト列を読む。文字列 1 個の上限を指定する。
     *
     * <p>Connector は埋め込みの大きな文字列（Generic の GLB 関連 JSON など）を含むため、
     * 上限を入力全体（{@link #MAX_INPUT_BYTES}、Connector は {@code MAX_CONNECTOR_BYTES}）に合わせて使う。
     * 入力自体が上限で守られているので、文字列だけ別に 1 MiB で切る必要が無い。
     */
    public static Result parse(byte[] utf8, int maxStringChars) {
        if (utf8 == null) {
            return new Result(ERR_SYNTAX, null);
        }
        if (utf8.length > MAX_INPUT_BYTES) {
            return new Result(ERR_TOO_LONG, null);
        }
        return parse(new String(utf8, StandardCharsets.UTF_8), maxStringChars);
    }

    /** 文字列を読む（文字列の上限は {@link #MAX_STRING_BYTES}）。 */
    public static Result parse(String text) {
        return parse(text, MAX_STRING_BYTES);
    }

    private static Result parse(String text, int maxStringChars) {
        if (text == null) {
            return new Result(ERR_SYNTAX, null);
        }
        Parser parser = new Parser(text, maxStringChars);
        try {
            parser.skipWhitespace();
            Object value = parser.readValue(0);
            parser.skipWhitespace();
            if (!parser.atEnd()) {
                throw new SyntaxError(ERR_SYNTAX);
            }
            return new Result(OK, value);
        } catch (SyntaxError error) {
            return new Result(error.code, null);
        }
    }

    /** 内部用の失敗（外へは出さない）。 */
    private static final class SyntaxError extends RuntimeException {
        private final int code;

        SyntaxError(int code) {
            super(null, null, false, false);
            this.code = code;
        }
    }

    private static final class Parser {
        private final String text;
        private final int maxStringChars;
        private int index;

        Parser(String text, int maxStringChars) {
            this.text = text;
            this.maxStringChars = maxStringChars;
        }

        boolean atEnd() {
            return index >= text.length();
        }

        void skipWhitespace() {
            while (!atEnd()) {
                char c = text.charAt(index);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    index++;
                } else {
                    return;
                }
            }
        }

        Object readValue(int depth) {
            if (depth > MAX_DEPTH) {
                throw new SyntaxError(ERR_TOO_DEEP);
            }
            if (atEnd()) {
                throw new SyntaxError(ERR_SYNTAX);
            }
            char c = text.charAt(index);
            switch (c) {
                case '{':
                    return readObject(depth);
                case '[':
                    return readArray(depth);
                case '"':
                    return readString();
                case 't':
                    expect("true");
                    return Boolean.TRUE;
                case 'f':
                    expect("false");
                    return Boolean.FALSE;
                case 'n':
                    expect("null");
                    return null;
                default:
                    return readNumber();
            }
        }

        private Map<String, Object> readObject(int depth) {
            Map<String, Object> map = new LinkedHashMap<>();
            index++; // '{'
            skipWhitespace();
            if (!atEnd() && text.charAt(index) == '}') {
                index++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (atEnd() || text.charAt(index) != '"') {
                    throw new SyntaxError(ERR_SYNTAX);
                }
                String key = readString();
                skipWhitespace();
                if (atEnd() || text.charAt(index) != ':') {
                    throw new SyntaxError(ERR_SYNTAX);
                }
                index++;
                skipWhitespace();
                map.put(key, readValue(depth + 1));
                skipWhitespace();
                if (atEnd()) {
                    throw new SyntaxError(ERR_SYNTAX);
                }
                char next = text.charAt(index);
                if (next == ',') {
                    index++;
                    continue;
                }
                if (next == '}') {
                    index++;
                    return map;
                }
                throw new SyntaxError(ERR_SYNTAX);
            }
        }

        private List<Object> readArray(int depth) {
            List<Object> list = new ArrayList<>();
            index++; // '['
            skipWhitespace();
            if (!atEnd() && text.charAt(index) == ']') {
                index++;
                return list;
            }
            while (true) {
                skipWhitespace();
                list.add(readValue(depth + 1));
                skipWhitespace();
                if (atEnd()) {
                    throw new SyntaxError(ERR_SYNTAX);
                }
                char next = text.charAt(index);
                if (next == ',') {
                    index++;
                    continue;
                }
                if (next == ']') {
                    index++;
                    return list;
                }
                throw new SyntaxError(ERR_SYNTAX);
            }
        }

        private String readString() {
            index++; // '"'
            StringBuilder builder = new StringBuilder();
            while (true) {
                if (atEnd()) {
                    throw new SyntaxError(ERR_SYNTAX);
                }
                char c = text.charAt(index++);
                if (c == '"') {
                    return builder.toString();
                }
                if (c == '\\') {
                    if (atEnd()) {
                        throw new SyntaxError(ERR_SYNTAX);
                    }
                    char escape = text.charAt(index++);
                    switch (escape) {
                        case '"': builder.append('"'); break;
                        case '\\': builder.append('\\'); break;
                        case '/': builder.append('/'); break;
                        case 'b': builder.append('\b'); break;
                        case 'f': builder.append('\f'); break;
                        case 'n': builder.append('\n'); break;
                        case 'r': builder.append('\r'); break;
                        case 't': builder.append('\t'); break;
                        case 'u':
                            if (index + 4 > text.length()) {
                                throw new SyntaxError(ERR_SYNTAX);
                            }
                            try {
                                builder.append((char) Integer.parseInt(text.substring(index, index + 4), 16));
                            } catch (NumberFormatException error) {
                                throw new SyntaxError(ERR_SYNTAX);
                            }
                            index += 4;
                            break;
                        default:
                            throw new SyntaxError(ERR_SYNTAX);
                    }
                    continue;
                }
                if (c < 0x20) {
                    throw new SyntaxError(ERR_SYNTAX);
                }
                builder.append(c);
                if (builder.length() > maxStringChars) {
                    throw new SyntaxError(ERR_TOO_LONG);
                }
            }
        }

        private Double readNumber() {
            int start = index;
            if (!atEnd() && text.charAt(index) == '-') {
                index++;
            }
            // JSON は先頭 0 を許さない（`01` は不正）。
            if (!atEnd() && text.charAt(index) == '0') {
                index++;
                if (!atEnd() && Character.isDigit(text.charAt(index))) {
                    throw new SyntaxError(ERR_SYNTAX);
                }
            } else {
                boolean intDigits = false;
                while (!atEnd() && Character.isDigit(text.charAt(index))) {
                    index++;
                    intDigits = true;
                }
                if (!intDigits) {
                    throw new SyntaxError(ERR_SYNTAX);
                }
            }
            if (!atEnd() && text.charAt(index) == '.') {
                index++;
                boolean fraction = false;
                while (!atEnd() && Character.isDigit(text.charAt(index))) {
                    index++;
                    fraction = true;
                }
                if (!fraction) {
                    throw new SyntaxError(ERR_SYNTAX);
                }
            }
            if (!atEnd() && (text.charAt(index) == 'e' || text.charAt(index) == 'E')) {
                index++;
                if (!atEnd() && (text.charAt(index) == '-' || text.charAt(index) == '+')) {
                    index++;
                }
                boolean expDigits = false;
                while (!atEnd() && Character.isDigit(text.charAt(index))) {
                    index++;
                    expDigits = true;
                }
                if (!expDigits) {
                    throw new SyntaxError(ERR_SYNTAX);
                }
            }
            try {
                return Double.valueOf(text.substring(start, index));
            } catch (NumberFormatException error) {
                throw new SyntaxError(ERR_SYNTAX);
            }
        }

        private void expect(String literal) {
            if (index + literal.length() > text.length()
                    || !text.regionMatches(index, literal, 0, literal.length())) {
                throw new SyntaxError(ERR_SYNTAX);
            }
            index += literal.length();
        }
    }
}
