package ekiden.domain

import kotlinx.serialization.Serializable

private const val MILLIS_PER_SECOND = 1_000L
private const val SECONDS_PER_MINUTE = 60L

/**
 * タイム。ミリ秒の整数で持つ。
 *
 * Note: 浮動小数にすると、区間の合計と総合の一致を厳密に検算できない。
 */
@Serializable
@JvmInline
value class RaceTime(val millis: Long) : Comparable<RaceTime> {
    init {
        require(millis > 0) { "タイムは正の値: $millis" }
    }

    override fun compareTo(other: RaceTime) = millis.compareTo(other.millis)

    operator fun plus(other: RaceTime) = RaceTime(millis + other.millis)

    companion object {
        private val pattern = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})""")

        /** `14:15` や `1:05:57`。読めなければ null。 */
        fun parse(text: String): RaceTime? {
            val (h, m, s) = pattern.matchEntire(text.trim())?.destructured ?: return null
            val minutes = m.toLong()
            val seconds = s.toLong()
            val valid = seconds < SECONDS_PER_MINUTE && (h.isEmpty() || minutes < SECONDS_PER_MINUTE)
            val total = (h.ifEmpty { "0" }.toLong() * SECONDS_PER_MINUTE + minutes) * SECONDS_PER_MINUTE + seconds
            return if (valid && total > 0) RaceTime(total * MILLIS_PER_SECOND) else null
        }
    }
}

/**
 * 走った結果。
 *
 * Note: タイムを null 可にはしない。「棄権」と「読み取れなかった」の区別が消えるため。
 * 種類を増やすと `when` がコンパイルエラーになり、集計の直し忘れに気づける。
 */
@Serializable
sealed interface Outcome {
    @Serializable
    data class Finished(val time: RaceTime) : Outcome

    @Serializable
    data object DidNotStart : Outcome

    @Serializable
    data object DidNotFinish : Outcome

    @Serializable
    data class Disqualified(val reason: String?) : Outcome
}

@Serializable
enum class Gender { WOMEN, MEN }

/**
 * 最高記録を比べてよい単位。
 *
 * Note: 駅伝の区間は距離が同じでも起伏が違うので、同じコースの同じ区間どうしでだけ比べる。
 * 距離は 4.0975km のような端数があるため、0.1m単位の整数で持つ。
 */
@Serializable
sealed interface Discipline {
    @Serializable
    data class RelayLeg(val course: String, val gender: Gender, val leg: Int, val decimeters: Int) : Discipline
}

/**
 * 紙面に書かれていたままの選手。
 *
 * Note: 外字や異体字もここでは直さない。直した値だけを残すと、読み替え表の誤りを
 * 後から直せない。表示名や検索の鍵は [Rules] で毎回求める。
 */
@Serializable
data class PrintedRunner(
    val name: String,
    val kana: String?,
    val grade: Int?,
    val team: String,
    val area: String?,
)

/** 原本の1行の中身。区間の成績と、チームの総合成績。 */
@Serializable
sealed interface RowContent {
    val race: RaceId
    val bib: Int
    val outcome: Outcome

    @Serializable
    data class Leg(
        override val race: RaceId,
        override val bib: Int,
        val discipline: Discipline.RelayLeg,
        val runner: PrintedRunner,
        override val outcome: Outcome,
    ) : RowContent

    @Serializable
    data class Team(
        override val race: RaceId,
        override val bib: Int,
        val team: String,
        val area: String?,
        override val outcome: Outcome,
    ) : RowContent
}

/** 値がどの原本の何ページ・何行目にあったか。疑わしい値を人が原本で確かめるために持つ。 */
@Serializable
data class SourceRef(val documentSha256: String, val page: Int, val line: Int)
