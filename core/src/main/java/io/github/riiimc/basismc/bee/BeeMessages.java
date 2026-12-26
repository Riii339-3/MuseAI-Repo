package io.github.riiimc.basismc.bee;

/**
 * BEE の読み込み結果としてユーザーへ見せてよい文言。
 *
 * <p><b>どの失敗でも同じ文言を返す。</b> 失敗の種類を区別できると、
 * 暗号文の改ざんに対する手掛かり（パディングオラクル）を与えてしまうため
 * （{@code docs/phase0/03-security-licensing.md} §2.1）。
 *
 * <p>調査・診断用の詳細はログにだけ出し、この文言に混ぜない。
 * Native 側の {@code PUBLIC_ERROR_MESSAGE} と同じ内容を保つ（CI で一致を検査する）。
 */
public final class BeeMessages {

    /** 外部へ出してよい唯一の文言。 */
    public static final String PUBLIC_ERROR = "破損または非対応の BEE です。";

    private BeeMessages() {
    }
}
