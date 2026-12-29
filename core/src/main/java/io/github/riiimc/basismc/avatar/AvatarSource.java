package io.github.riiimc.basismc.avatar;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * アバターの入力元（利用者が GUI で指定するもの）。二種類だけを受け付ける。
 *
 * <ul>
 *   <li>{@link Kind#FILE}: <b>絶対パス</b>のローカルファイル（BEE）。相対パスは拒否する。</li>
 *   <li>{@link Kind#URL}: <b>https</b> の raw ダウンロードリンク。ユーザー情報（{@code user:pass@}）と
 *       空白・制御文字は拒否する。</li>
 * </ul>
 *
 * <p><b>表示と記録</b>: {@link #toString()} とログ用の {@link #label()} は、絶対パス・URL の全体を出さない。
 * パスはファイル名だけ、URL は {@code scheme://host/<SHA-256 先頭 8 桁>}（Rust の {@code redact_url} と同じ形）。
 * 公開リポジトリのログに利用者の場所が残らないようにするため。
 *
 * <p>この型はファイルへのアクセスも通信もしない。存在確認と取得は呼び出し側（ローダー）が行う。
 */
public final class AvatarSource {

    /** 入力の上限（文字数）。 */
    public static final int MAX_INPUT_CHARS = 2048;

    public static final int OK = 0;
    public static final int ERR_EMPTY = -1;
    public static final int ERR_TOO_LONG = -2;
    public static final int ERR_CONTROL = -3;
    public static final int ERR_NOT_ABSOLUTE = -4;
    public static final int ERR_NOT_HTTPS = -5;
    public static final int ERR_USERINFO = -6;
    public static final int ERR_HOST = -7;

    /** 入力の種類。 */
    public enum Kind { FILE, URL }

    /** 解析結果。失敗時 `source` は null。 */
    public record Result(int code, AvatarSource source) {
        public boolean ok() {
            return code == OK;
        }
    }

    private final Kind kind;
    private final String value;

    private AvatarSource(Kind kind, String value) {
        this.kind = kind;
        this.value = value;
    }

    /** 入力文字列を解析する。前後の空白は除く。 */
    public static Result parse(String input) {
        if (input == null) {
            return new Result(ERR_EMPTY, null);
        }
        String text = input.strip();
        if (text.isEmpty()) {
            return new Result(ERR_EMPTY, null);
        }
        if (text.length() > MAX_INPUT_CHARS) {
            return new Result(ERR_TOO_LONG, null);
        }
        for (int i = 0; i < text.length(); i++) {
            if (Character.isISOControl(text.charAt(i))) {
                return new Result(ERR_CONTROL, null);
            }
        }
        if (looksLikeUrl(text)) {
            return parseUrl(text);
        }
        return parseFile(text);
    }

    private static boolean looksLikeUrl(String text) {
        return text.regionMatches(true, 0, "http://", 0, 7)
                || text.regionMatches(true, 0, "https://", 0, 8)
                || text.contains("://");
    }

    private static Result parseFile(String text) {
        Path path;
        try {
            path = Path.of(text);
        } catch (RuntimeException e) {
            return new Result(ERR_NOT_ABSOLUTE, null);
        }
        if (!path.isAbsolute()) {
            return new Result(ERR_NOT_ABSOLUTE, null);
        }
        return new Result(OK, new AvatarSource(Kind.FILE, path.normalize().toString()));
    }

    private static Result parseUrl(String text) {
        if (!text.regionMatches(true, 0, "https://", 0, 8)) {
            return new Result(ERR_NOT_HTTPS, null);
        }
        URI uri;
        try {
            uri = new URI(text);
        } catch (Exception e) {
            return new Result(ERR_HOST, null);
        }
        String authority = uri.getRawAuthority();
        if (uri.getUserInfo() != null || (authority != null && authority.contains("@"))) {
            return new Result(ERR_USERINFO, null);
        }
        if (uri.getHost() == null || uri.getHost().isEmpty()) {
            return new Result(ERR_HOST, null);
        }
        return new Result(OK, new AvatarSource(Kind.URL, text));
    }

    public Kind kind() {
        return kind;
    }

    /**
     * 実際の値（絶対パス・URL 全体）。ローダーが開くためだけに使う。ログへ出してはいけない。
     */
    public String value() {
        return value;
    }

    /** ログ・表示用の伏せ字。 */
    public String label() {
        if (kind == Kind.FILE) {
            Path name = Path.of(value).getFileName();
            return "ファイル: " + (name == null ? "(名前なし)" : name.toString());
        }
        URI uri = URI.create(value);
        return "URL: https://" + uri.getHost() + "/" + shortHash(value);
    }

    @Override
    public String toString() {
        return "AvatarSource[" + label() + "]";
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof AvatarSource that && kind == that.kind && value.equals(that.value);
    }

    @Override
    public int hashCode() {
        return value.hashCode() * 31 + kind.hashCode();
    }

    private static String shortHash(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(8);
            for (int i = 0; i < 4; i++) {
                out.append(String.format(Locale.ROOT, "%02x", hash[i] & 0xFF));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
