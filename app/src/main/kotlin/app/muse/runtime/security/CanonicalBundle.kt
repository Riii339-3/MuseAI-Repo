// ASSUMPTION: 設計書 §4.2 のバイト列レイアウトをそのまま実装する。
//   ASCII("MUSE-BUNDLE-v1") + 0x0A + field(entryId) + field(code) + field(manifest_json) + field(triggers_json)
//   field(x) = uint64_big_endian(byteLength(UTF-8(x))) + UTF-8(x)
// ASSUMPTION: `revision_no` はローカル連番のため含めない（§4.2）。承認MACにも含めない。
// ASSUMPTION: 正規化（改行LF/BOM除去/JSONキーソート）は「取り込み時に1回」行い、
//             このクラスは正規化済み文字列を受け取ってバイト列化するだけにする（§2.5-5）。
package app.muse.runtime.security

import app.muse.runtime.core.EntryId
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * ハッシュ対象の正規化バンドル（設計書 §4.2）。
 *
 * 「コードだけでなく、いつ・何をトリガーに実行するかまで」を含めることで、
 * トリガー条件だけを差し替える攻撃を防ぐ。
 *
 * INV-1: [toBytes] が返すのはこのインスタンスが保持する文字列の UTF-8 バイト列のみ。
 * ハッシュ検証後に DB を読み直さず、このオブジェクトを実行に使う。
 */
class CanonicalBundle(
    val entryId: EntryId,
    /** 正規化済み JS 全文。 */
    val code: String,
    /** 正規化済み manifest JSON（キー辞書順・空白なし）。 */
    val manifestJson: String,
    /** 正規化済み triggers JSON（キー辞書順・空白なし・key 昇順）。 */
    val triggersJson: String,
) {

    /**
     * 設計書 §4.2 のバイト列表現。
     *
     * `field(x)` は「長さ接頭辞 + 本体」で、フィールド境界のずらし攻撃を排除する。
     */
    fun toBytes(): ByteArray {
        val out = ByteArrayOutputStream(estimateSize())
        out.write(MAGIC)
        out.write(0x0A)
        writeField(out, entryId.value)
        writeField(out, code)
        writeField(out, manifestJson)
        writeField(out, triggersJson)
        return out.toByteArray()
    }

    private fun estimateSize(): Int {
        val sum = entryId.value.length + code.length + manifestJson.length + triggersJson.length
        // UTF-8 で最大 3 倍 + フィールド長接頭辞 8*4 + MAGIC
        return (sum * 3) + 32 + MAGIC.size
    }

    private fun writeField(out: ByteArrayOutputStream, value: String) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        writeUInt64BE(out, bytes.size.toLong())
        out.write(bytes)
    }

    /** big-endian の 64bit 長さ（設計書 §4.2 の uint64_big_endian）。 */
    private fun writeUInt64BE(out: ByteArrayOutputStream, value: Long) {
        require(value >= 0) { "length must be non-negative" }
        for (shift in 56 downTo 0 step 8) {
            out.write(((value ushr shift) and 0xFF).toInt())
        }
    }

    /** コピー（実行スナップショットと検証対象の同一性を保つため、文字列は不変で共有する）。 */
    fun snapshot(): CanonicalBundle = CanonicalBundle(entryId, code, manifestJson, triggersJson)

    override fun toString(): String =
        "CanonicalBundle(entryId=${entryId.value}, code=${code.length}chars, " +
            "manifest=${manifestJson.length}chars, triggers=${triggersJson.length}chars)"

    companion object {
        /** 設計書 §4.2 のバージョン識別子。 */
        val MAGIC: ByteArray = "MUSE-BUNDLE-v1".toByteArray(StandardCharsets.US_ASCII)

        /** 承認 MAC のドメイン分離用識別子（設計書 §4.2）。 */
        val APPROVAL_MAGIC: ByteArray = "MUSE-APPROVAL-v1".toByteArray(StandardCharsets.US_ASCII)

        /**
         * `MAGIC + 0x0A + field(entryId)` のバイト数（= code フィールドが始まるオフセット）。
         *
         * INV-1: 検証済みバイト列から実行用コードを取り出す際に、このオフセットを使って
         * 「ハッシュ対象と同一のバイト列」であることを保証する。
         */
        fun headerSize(entryId: EntryId): Int =
            MAGIC.size + 1 + 8 + entryId.value.toByteArray(StandardCharsets.UTF_8).size
    }
}
