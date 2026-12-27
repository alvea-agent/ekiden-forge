package ekiden.ingest

import ekiden.domain.Gender
import ekiden.domain.RaceTime

data class Position(val page: Int, val line: Int)

enum class ProblemCode {
    MISSING_SECTION,
    UNEXPECTED_LINE,
    UNEXPECTED_END,
    LEG_COUNT_MISMATCH,
    CUMULATIVE_MISMATCH,
    TOTAL_MISMATCH,
    RANK_ORDER,
    LISTS_DISAGREE,
    MISSING_IN_LIST,
    DUPLICATE_BIB,
}

/** 取り込めない理由。機械で集計できるコードと、人が原本を開いて確かめるための位置を持つ。 */
data class Problem(val code: ProblemCode, val at: Position?, val detail: String)

data class LegSpec(val number: Int, val decimeters: Int)

data class LegEntry(
    val name: String,
    val grade: Int?,
    val kana: String,
    val cumulativeRank: Int,
    val cumulative: RaceTime,
    val rank: Int,
    val time: RaceTime,
    val at: Position,
)

data class TeamEntry(
    val rank: Int,
    val bib: Int,
    val total: RaceTime,
    val team: String,
    val area: String,
    val legs: List<LegEntry>,
    val at: Position,
)

/** 区間リストの1行。総合成績とは別の表なので、突き合わせに使う。 */
data class LegListEntry(
    val leg: Int,
    val rank: Int,
    val bib: Int,
    val time: RaceTime,
    val team: String,
    val name: String,
    val grade: Int?,
    val at: Position,
)

data class RelayRace(
    val gender: Gender,
    val legs: List<LegSpec>,
    val teams: List<TeamEntry>,
    val legList: List<LegListEntry>,
)

sealed interface Parsed {
    data class Ok(val races: List<RelayRace>) : Parsed
    data class Failed(val problems: List<Problem>) : Parsed
}
