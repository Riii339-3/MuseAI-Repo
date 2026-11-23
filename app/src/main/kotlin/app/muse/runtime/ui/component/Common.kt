// ASSUMPTION: 画面共通の小さな部品（設計書 §1.3 の ui/ 配下）。外部ライブラリは足さない。
// INV-8: ここで表示する文字列に秘匿値を足さない（渡されたものをそのまま描くだけ）。
package app.muse.runtime.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.muse.runtime.core.Tier
import app.muse.runtime.ui.theme.TierColors

/** Tier バッジ（色 + 文字の両方で伝える）。 */
@Composable
fun TierBadge(tier: Tier?, modifier: Modifier = Modifier) {
    Text(
        text = TierColors.label(tier),
        style = MaterialTheme.typography.labelMedium,
        color = TierColors.of(tier),
        fontWeight = FontWeight.SemiBold,
        modifier = modifier
            .background(TierColors.container(tier), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** セクション見出し。 */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(top = 16.dp, bottom = 6.dp),
    )
}

/** ラベルと値の 1 行。 */
@Composable
fun LabeledRow(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color? = null) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.36f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor ?: MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(0.64f),
        )
    }
}

/** 等幅のコード塊（行番号付き・折り返しなし）。 */
@Composable
fun CodeBlock(
    code: String,
    modifier: Modifier = Modifier,
    showLineNumbers: Boolean = true,
) {
    val lines = code.split('\n')
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .padding(12.dp),
    ) {
        lines.forEachIndexed { index, line ->
            Row {
                if (showLineNumbers) {
                    Text(
                        text = "%4d ".format(index + 1),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = visualizeInvisible(line),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    // 折り返さない（設計書 §4.4-2: 横スクロール）
                    softWrap = false,
                )
            }
        }
    }
}

/** 情報カード。 */
@Composable
fun InfoCard(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("  ", style = MaterialTheme.typography.bodySmall)
                }
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            content.invoke(this)
        }
    }
}

/**
 * 不可視文字・制御文字の可視化（設計書 §4.4-2: ゼロ幅文字や双方向制御文字を表示で暴く）。
 *
 * ASSUMPTION: 表示を崩さないため、Unicode の制御・書式・分離記号（Cc/Cf/Zl/Zp）だけを
 *             記号へ置換する。通常の空白・改行はそのまま（行単位で描画するため改行は来ない）。
 */
fun visualizeInvisible(line: String): String {
    if (line.none { it.isInvisible() }) return line
    return buildString(line.length + 16) {
        line.forEach { ch ->
            when {
                ch == '\t' -> append("→   ")
                ch.isInvisible() -> append("⟪U+%04X⟫".format(ch.code))
                else -> append(ch)
            }
        }
    }
}

/** 不可視・制御文字か（表示上の可視化対象）。 */
private fun Char.isInvisible(): Boolean {
    val type = Character.getType(this)
    return when (type) {
        Character.CONTROL.toInt(),
        Character.FORMAT.toInt(),
        Character.LINE_SEPARATOR.toInt(),
        Character.PARAGRAPH_SEPARATOR.toInt(),
        Character.SURROGATE.toInt(),
        -> true
        else -> this == '\u00A0' || (this in '\u200B'..'\u200F') || (this in '\u202A'..'\u202E')
    }
}
