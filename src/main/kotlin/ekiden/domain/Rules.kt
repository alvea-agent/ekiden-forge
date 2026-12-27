package ekiden.domain

import kotlinx.serialization.Serializable
import java.text.Normalizer

/** 名寄せの候補を探すための鍵。一致しても同一人物とは限らない。 */
@Serializable
@JvmInline
value class NameKey(val value: String)

/**
 * 名前の読み方の規則。版ごとに固定する。
 *
 * 同じ履歴でも、規則が変われば検索や名寄せの候補は変わる。だから確定のたびに
 * 使った規則の版も記録し、過去の版は当時の規則のまま再現する。
 *
 * Note: 既存の版の値は書き換えない。直すときは `V2` を足す。
 */
@Serializable
enum class Rules(private val glyphs: Map<Char, String>, private val variants: Map<String, String>) {
    V1(
        // 全国高校駅伝の記録PDFで使われる外字。字形と読み仮名の両方で確認した。
        glyphs = mapOf('\uE00B' to "𠮷", '\uE122' to "辻", '\uE1B9' to "梅"),
        // Note: 異体字は検索の鍵だけで揃える。表示では本人の字を残す。
        variants = mapOf("𠮷" to "吉", "髙" to "高", "﨑" to "崎", "濵" to "浜", "邊" to "辺", "邉" to "辺", "齋" to "斎"),
    ),
    ;

    /** 外字を読める文字に直した表示名。 */
    fun display(printed: String): String = printed.map { glyphs[it] ?: it.toString() }.joinToString("")

    /** 読み替え表にない外字。黙って落とすと別人の名前になるので、取り込みと状態表示で知らせる。 */
    fun unknownGlyphs(printed: String): List<Char> = printed.filter { it in PRIVATE_USE && it !in glyphs }.toList()

    fun nameKey(printed: String): NameKey {
        val folded = variants.entries.fold(display(printed)) { text, (from, to) -> text.replace(from, to) }
        return NameKey(Normalizer.normalize(folded, Normalizer.Form.NFKC).filterNot(Char::isWhitespace))
    }
}

private val PRIVATE_USE = '\uE000'..'\uF8FF'
