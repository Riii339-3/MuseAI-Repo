// ASSUMPTION: 設計書 §1.3 の `ui/` 配下。P0 では「空画面」のみを提供する。
// ASSUMPTION: Compose を使う。テーマは P6 で theme/ に切り出すまで Material3 既定色を使う。
// ASSUMPTION: 画面遷移・権限要求・常駐開始は P6 の完成版で実装し、ここでは行わない。
package app.muse.runtime.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Muse Runtime の起動画面。
 *
 * P0 ではビルド基盤の動作確認のみを目的としたプレースホルダ。
 * 承認一覧（ApprovalList）・ホーム（Home）・ヘルスチェック（HealthCheck）への導線は P6 で追加する。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PlaceholderScreen()
                }
            }
        }
    }
}

@Composable
private fun PlaceholderScreen() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Muse Runtime",
            style = MaterialTheme.typography.headlineMedium,
        )
        Text(
            text = "ビルド基盤 P0 のプレースホルダ画面です。",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}
