// ASSUMPTION: 設計書 §1.3 の `ui/theme/`。外部ライブラリを増やさないため、
//             Material3 の既定配色をラップした最小のテーマだけを置く。
//             - ダーク/ライトは端末設定に追従（設計書は指定しないため保守的）
//             - 動的配色（Material You）は使わない（Tier バッジの色が端末で変わると
//               危険度の伝達が壊れるため、Tier 色は固定にする）
// ASSUMPTION: Tier の色は「緑 / 橙 / 赤」に固定し、色だけに依存しないようラベルも必ず併記する。
package app.muse.runtime.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import app.muse.runtime.core.Tier

/** Tier の表示色（固定。ダーク/ライトで別の値を使う）。 */
object TierColors {
    val safeLight = Color(0xFF1B5E20)
    val safeDark = Color(0xFF81C784)
    val elevatedLight = Color(0xFF8C4A00)
    val elevatedDark = Color(0xFFFFB74D)
    val criticalLight = Color(0xFFB3261E)
    val criticalDark = Color(0xFFEF9A9A)

    @Composable
    fun of(tier: Tier?) = when (tier) {
        Tier.SAFE -> if (isSystemInDarkTheme()) safeDark else safeLight
        Tier.ELEVATED -> if (isSystemInDarkTheme()) elevatedDark else elevatedLight
        Tier.CRITICAL -> if (isSystemInDarkTheme()) criticalDark else criticalLight
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    /** 背景用（淡色）。 */
    @Composable
    fun container(tier: Tier?) = of(tier).copy(alpha = 0.12f)

    /** Tier の日本語名（色に依存させない）。 */
    fun label(tier: Tier?): String = when (tier) {
        Tier.SAFE -> "Tier 0・安全"
        Tier.ELEVATED -> "Tier 1・要承認"
        Tier.CRITICAL -> "Tier 2・重要"
        null -> "Tier 不明"
    }
}

@Composable
fun MuseTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = if (dark) darkColorScheme() else lightColorScheme(),
        content = content,
    )
}
