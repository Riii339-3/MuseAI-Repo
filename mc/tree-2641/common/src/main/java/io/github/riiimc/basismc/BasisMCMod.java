package io.github.riiimc.basismc;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * BasisMC の共通初期化。
 *
 * <p>このクラスは Minecraft にもローダーにも依存しない。ローダー固有の初期化は
 * {@code fabric.BasisMCFabric} / {@code neoforge.BasisMCNeoForge}（Loader Adapter）が行い、
 * 共通側はローダー API を直接呼ばない（仕様書 §6.2）。
 *
 * <p>Phase 1 では「起動して初期化できたこと」だけを確認する。VR・描画・ネットワーク・
 * アバターの実装は以降のフェーズ。
 */
public final class BasisMCMod {

    public static final String MOD_ID = "basismc";

    /** このノードが対象とする Minecraft バージョン。Stonecutter がノードごとに置き換える。 */
    public static final String MINECRAFT_VERSION = /*$ minecraft*/ "26.4.1";

    /** 表示名。ログ・UI・メタデータで共通に使う。 */
    public static final String MOD_NAME = "BasisMC";

    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static boolean initialized;

    private BasisMCMod() {
    }

    /**
     * ローダー側から一度だけ呼ばれる共通初期化。
     *
     * @param loader ローダー名（{@code "fabric"} / {@code "neoforge"} / {@code "forge"}）。
     *               ログと診断のためだけに使い、処理の分岐には使わない。
     */
    public static synchronized void initialize(String loader) {
        if (initialized) {
            LOGGER.warn("{} は既に初期化済みです（loader={}）", MOD_NAME, loader);
            return;
        }
        initialized = true;
        LOGGER.info("{} を初期化しました（loader={}, Minecraft {}）", MOD_NAME, loader, MINECRAFT_VERSION);
    }

    public static boolean isInitialized() {
        return initialized;
    }

    public static Logger logger() {
        return LOGGER;
    }
}
