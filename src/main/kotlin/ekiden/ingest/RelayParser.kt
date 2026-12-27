package ekiden.ingest

import ekiden.domain.Gender
import ekiden.domain.RaceTime

/**
 * 全国高校駅伝の記録PDFを読む。
 *
 * Note: 想定外の行は読み飛ばさず、文書全体を失敗にする。1行ずれると以降の
 * 選手とタイムの組が全部ずれ、もっともらしい誤データになるため。
 * 崩れた表をモデルに読ませる場合も、結果は同じ [check] を通す。
 */
object RelayParser {
    fun parse(pages: List<PageText>): Parsed = try {
        Parsed.Ok(sections(pages).map(::readRace))
    } catch (e: LayoutException) {
        Parsed.Failed(listOf(e.problem))
    }

    private data class Section(val gender: Gender, val pages: List<PageText>)

    /** 男女の見出しは最初のページにしかないので、続きのページは直前の見出しに属する。 */
    private fun sections(pages: List<PageText>): List<Section> {
        val byGender = linkedMapOf<Gender, MutableList<PageText>>()
        var current: Gender? = null
        pages.forEach { page ->
            current = page.lines.firstNotNullOfOrNull(::genderOf) ?: current
            current?.let { byGender.getOrPut(it) { mutableListOf() } += page }
        }
        if (byGender.isEmpty()) fail(ProblemCode.MISSING_SECTION, null, "男女の見出しがない")
        return byGender.map { (gender, own) -> Section(gender, own) }
    }

    private fun genderOf(line: String) = when (line.trim()) {
        "女子 駅伝" -> Gender.WOMEN
        "男子 駅伝" -> Gender.MEN
        else -> null
    }

    private fun readRace(section: Section): RelayRace {
        val tables = section.pages.filter { page ->
            page.lines.any { it == TABLE_HEADER } && page.lines.none { it.trim() == LEG_LIST_TITLE }
        }
        val first = tables.firstOrNull() ?: fail(ProblemCode.MISSING_SECTION, null, "${section.gender}の総合成績がない")
        val legs = legSpecs(first)
        return RelayRace(
            gender = section.gender,
            legs = legs,
            teams = tables.flatMap { TeamTable(it, legs.size).read() },
            legList = section.pages.filter { p -> p.lines.any { it.trim() == LEG_LIST_TITLE } }.flatMap(::readLegList),
        )
    }

    private fun legSpecs(page: PageText): List<LegSpec> = page.lines.zipWithNext().mapNotNull { (a, b) ->
        val number = LEG_TITLE.matchEntire(a.trim())?.groupValues?.get(1)?.let(::digit)
        val distance = DISTANCE.matchEntire(b.trim())?.groupValues?.get(1)
        if (number != null && distance != null) LegSpec(number, decimeters(distance)) else null
    }

    private fun decimeters(kilometers: String) = kilometers.toBigDecimal().movePointRight(KM_TO_DM).intValueExact()

    private fun readLegList(page: PageText): List<LegListEntry> {
        val leg = page.lines.firstNotNullOfOrNull { LEG_LIST_LEG.find(it)?.groupValues?.get(1)?.let(::digit) }
            ?: fail(ProblemCode.MISSING_SECTION, Position(page.page, 0), "区間番号がない")
        val start = page.lines.indexOfFirst { it.startsWith("----") } + 1
        return page.lines.withIndex().drop(start)
            .filter { (_, text) -> text.isNotBlank() && !text.startsWith("凡例") }
            .map { (index, text) -> legListEntry(leg, text, Position(page.page, index + 1)) }
    }

    private fun legListEntry(leg: Int, text: String, at: Position): LegListEntry {
        val match = LEG_LIST_ROW.matchEntire(text)
            ?: fail(ProblemCode.UNEXPECTED_LINE, at, text)
        val (rank, bib, time, team, runner) = match.destructured
        val (name, grade) = nameAndGrade(runner)
        return LegListEntry(leg, rank.toInt(), bib.toInt(), requireTime(time, at), team, name, grade, at)
    }

    /** 区間番号は全角数字で書かれている。 */
    private fun digit(fullWidth: String) = fullWidth.single().digitToInt()

    private const val KM_TO_DM = 4
    private const val TABLE_HEADER = "順位 ﾅﾝﾊﾞｰ タイム チーム"
    private const val LEG_LIST_TITLE = "チーム順リスト／区間リスト"
    private val LEG_TITLE = Regex("""第 ([１-９]) 区""")
    private val DISTANCE = Regex("""\(\s*([\d.]+)km\s*\)""")
    private val LEG_LIST_LEG = Regex("""第 ([１-９]) 区\s*\(""")

    // 左半分がチーム順(読み捨て)、右半分が区間順。末尾は「NSR」「=SR」などの注記。
    private const val TEAM_ORDER_HALF = """\s*\d+\s+\d+\s+[\d:]+\s+\S+\s+\S+(?:\s+[A-Z=]+)*"""
    private const val LEG_ORDER_HALF = """\s+(\d+)\s+(\d+)\s+([\d:]+)\s+(\S+)\s+(.+?\(\d\))(?:\s+[=A-Z]+)*\s*"""
    private val LEG_LIST_ROW = Regex(TEAM_ORDER_HALF + LEG_ORDER_HALF)
}

/** 総合成績の1ページ。1校は「順位・番号・総合・注記・学校・地区・(氏名・カナ・通過・区間)×区間数」。 */
private class TeamTable(private val page: PageText, private val legCount: Int) {
    private val lines = page.lines.withIndex().filter { (_, text) -> text.isNotBlank() && !text.startsWith("凡例") }
    private var next = firstTeam()

    fun read(): List<TeamEntry> = buildList { while (next < lines.size) add(team()) }

    private fun firstTeam(): Int {
        val found = (0..lines.size - TEAM_HEAD).firstOrNull { i ->
            INTEGER.matches(lines[i].value) && INTEGER.matches(lines[i + 1].value) &&
                RaceTime.parse(lines[i + 2].value) != null
        }
        return found ?: fail(ProblemCode.MISSING_SECTION, Position(page.page, 0), "学校の行がない")
    }

    private fun team(): TeamEntry {
        val at = position()
        val rank = integer()
        val bib = integer()
        val total = take().let { requireTime(it, at) }
        while (next < lines.size && MARK.matches(lines[next].value)) next++
        return TeamEntry(rank, bib, total, take(), take(), List(legCount) { leg() }, at)
    }

    private fun leg(): LegEntry {
        val at = position()
        val (name, grade) = nameAndGrade(take())
        val kana = take().also { if (!KANA.matches(it)) fail(ProblemCode.UNEXPECTED_LINE, at, "カナではない: $it") }
        val (cumulativeRank, cumulative) = rankedTime()
        val (rank, time) = rankedTime()
        return LegEntry(name, grade, kana, cumulativeRank, cumulative, rank, time, at)
    }

    private fun rankedTime(): Pair<Int, RaceTime> {
        val at = position()
        val text = take()
        val match = RANKED_TIME.matchEntire(text) ?: fail(ProblemCode.UNEXPECTED_LINE, at, text)
        return match.groupValues[1].toInt() to requireTime(match.groupValues[2], at)
    }

    private fun integer(): Int {
        val at = position()
        val text = take()
        return text.takeIf(INTEGER::matches)?.toInt() ?: fail(ProblemCode.UNEXPECTED_LINE, at, text)
    }

    private fun position() = Position(page.page, (lines.getOrNull(next)?.index ?: page.lines.size) + 1)

    private fun take(): String =
        lines.getOrNull(next++)?.value ?: fail(ProblemCode.UNEXPECTED_END, Position(page.page, page.lines.size), "")

    private companion object {
        const val TEAM_HEAD = 3
        val INTEGER = Regex("""\d{1,3}""")
        val MARK = Regex("""[A-Z]{2,4}""")
        val KANA = Regex("""[ｦ-ﾟ･\-. ]+""")
        val RANKED_TIME = Regex("""\(\s*(\d+)\)\s*[*=]?\s*([\d:]+)""")
    }
}

internal class LayoutException(val problem: Problem) : Exception(problem.toString())

private fun fail(code: ProblemCode, at: Position?, detail: String): Nothing =
    throw LayoutException(Problem(code, at, detail))

private fun requireTime(text: String, at: Position) =
    RaceTime.parse(text) ?: fail(ProblemCode.UNEXPECTED_LINE, at, "タイムではない: $text")

private val NAME_AND_GRADE = Regex("""(.+)\((\d)\)""")

private fun nameAndGrade(text: String): Pair<String, Int?> =
    NAME_AND_GRADE.matchEntire(text)?.destructured?.let { (name, grade) -> name to grade.toInt() } ?: (text to null)
