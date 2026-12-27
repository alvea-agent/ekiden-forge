package ekiden.ingest

import ekiden.domain.RaceTime

/**
 * 読み取った値を、紙面の中の別の数字で検算する。1つでも合わなければ取り込まない。
 *
 * 区間タイムの合計、通過、総合、順位は互いに独立に印刷されている。
 * 総合成績と区間リストも別の表なので、同じ読み違いが両方で起きることは考えにくい。
 */
fun check(race: RelayRace): List<Problem> =
    race.teams.flatMap(::checkTimes) + checkTeams(race) + checkRanks(race) + checkAgainstLegList(race)

private fun checkTimes(team: TeamEntry): List<Problem> = buildList {
    var sum: RaceTime? = null
    team.legs.forEachIndexed { index, leg ->
        val running = sum?.plus(leg.time) ?: leg.time
        if (running != leg.cumulative) {
            add(Problem(ProblemCode.CUMULATIVE_MISMATCH, leg.at, "${team.team} ${index + 1}区: 合計と通過が違う"))
        }
        sum = leg.cumulative
    }
    if (sum != team.total) add(Problem(ProblemCode.TOTAL_MISMATCH, team.at, "${team.team}: 通過と総合が違う"))
}

private fun checkTeams(race: RelayRace): List<Problem> = buildList {
    if (race.legs.map { it.number } != (1..race.legs.size).toList()) {
        add(Problem(ProblemCode.LEG_COUNT_MISMATCH, null, "区間番号が連続しない: ${race.legs}"))
    }
    race.teams.groupBy { it.bib }.filterValues { it.size > 1 }.forEach { (bib, teams) ->
        add(Problem(ProblemCode.DUPLICATE_BIB, teams.last().at, "番号$bib が${teams.size}校"))
    }
}

/** 順位は、タイム順に並べたときの位置と一致する。同タイムは紙面の判定に従い、逆転だけを見る。 */
private fun checkRanks(race: RelayRace): List<Problem> {
    val total = race.teams.map { Ranked(it.rank, it.total, it.at) }
    val legs = race.legs.indices.flatMap { i ->
        listOf(
            race.teams.map { team -> team.legs[i].let { Ranked(it.rank, it.time, it.at) } },
            race.teams.map { team -> team.legs[i].let { Ranked(it.cumulativeRank, it.cumulative, it.at) } },
        )
    }
    return (listOf(total) + legs).flatMap(::outOfOrder)
}

private data class Ranked(val rank: Int, val time: RaceTime, val at: Position)

private fun outOfOrder(marks: List<Ranked>) = marks.sortedWith(compareBy({ it.rank }, { it.time }))
    .zipWithNext()
    .filter { (a, b) -> a.time > b.time }
    .map { (_, b) -> Problem(ProblemCode.RANK_ORDER, b.at, "順位${b.rank}がタイム順と合わない") }

private fun checkAgainstLegList(race: RelayRace): List<Problem> {
    val listed = race.legList.associateBy { it.leg to it.bib }
    val expected = race.teams.flatMap { team -> team.legs.mapIndexed { i, leg -> Triple(i + 1, team, leg) } }
    val differences = expected.mapNotNull { (number, team, leg) ->
        val other = listed[number to team.bib]
        val same = other != null && listOf(other.rank, other.time, other.name, other.grade, other.team) ==
            listOf(leg.rank, leg.time, leg.name, leg.grade, team.team)
        when {
            other == null -> Problem(ProblemCode.MISSING_IN_LIST, leg.at, "${team.team} ${number}区が区間リストにない")
            !same -> Problem(ProblemCode.LISTS_DISAGREE, leg.at, "${team.team} ${number}区: $other")
            else -> null
        }
    }
    val extra = race.legList.size - expected.size
    return differences + listOfNotNull(
        Problem(ProblemCode.MISSING_IN_LIST, null, "区間リストの行数が${extra}行違う").takeIf { extra != 0 },
    )
}
