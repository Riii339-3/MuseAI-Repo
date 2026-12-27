package io.github.riiimc.basismc.nativebridge;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

/**
 * ネイティブバッファの一括アクセス（U-17 / P2-5 の §7 対応）。
 *
 * <p>ダイレクト {@link FloatBuffer} を 1 度だけ取り、以後は JNI を叩かずに書く・読む。
 * 使えない環境（ネイティブが古い等）では 1 要素ずつの JNI へ自動で落ちる。
 */
final class BulkView {

    private final long pointer;
    private final int length;
    private FloatBuffer view;

    private BulkView(long pointer, int length, FloatBuffer view) {
        this.pointer = pointer;
        this.length = length;
        this.view = view;
    }

    /** バッファの先頭アドレスから作る。 */
    static BulkView of(long pointer, int length) {
        if (pointer == 0L || length <= 0) {
            throw new IllegalArgumentException("バッファの指定が不正です。");
        }
        ByteBuffer direct = NativeBridge.direct(pointer, length);
        return new BulkView(pointer, length, direct == null ? null : direct.asFloatBuffer());
    }

    /** 一括転送を使っているか。 */
    boolean isBulk() {
        return view != null;
    }

    /** 1 要素書く（範囲検査つき）。 */
    void put(int index, float value) {
        if (index < 0 || index >= length) {
            throw new IllegalArgumentException("添字が範囲外です: " + index);
        }
        if (view != null) {
            view.put(index, value);
            return;
        }
        NativeBridge.countJniCall();
        NativeBridge.bmcAnimBufferSet(pointer, length, index, value);
    }

    /** 1 要素読む（範囲検査つき）。 */
    float get(int index) {
        if (index < 0 || index >= length) {
            throw new IllegalArgumentException("添字が範囲外です: " + index);
        }
        if (view != null) {
            return view.get(index);
        }
        NativeBridge.countJniCall();
        return NativeBridge.bmcAnimBufferGet(pointer, length, index);
    }

    /** バッファを手放す（`close` で呼ぶ）。 */
    void release() {
        view = null;
    }
}
