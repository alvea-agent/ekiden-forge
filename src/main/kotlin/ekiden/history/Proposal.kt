package ekiden.history

import ekiden.domain.Actor
import ekiden.domain.AthleteId
import ekiden.domain.Event
import ekiden.domain.NameKey
import ekiden.domain.RaceId
import ekiden.domain.RowContent
import ekiden.domain.RowId

/**
 * まだ確定していない変更案。人もモデルも、文章ではなくイベント列で提案する。
 *
 * そのまま試せて、そのまま確定でき、何を提案したかも残る。
 */
data class Proposal(val base: Revision, val by: Actor, val events: List<Event>) {
    fun toCommand(requestId: String, history: History) =
        Command(requestId, base, by, history.current.rules, events)
}

data class BestChange(val key: BestKey, val before: Best?, val after: Best?)

sealed interface Preview {
    data class Applicable(val world: World, val bestChanges: List<BestChange>) : Preview
    data class Rejected(val violation: Violation) : Preview
}

/** 案を順に重ねた仮の状態。「案A」「案B」「両方」を、本体に触れずに比べるために使う。 */
fun World.preview(vararg proposals: Proposal): Preview =
    when (val applied = apply(proposals.flatMap { it.events })) {
        is Applied.Rejected -> Preview.Rejected(applied.violation)
        is Applied.Ok -> Preview.Applicable(applied.world, changes(bests, applied.world.bests))
    }

private fun changes(before: Map<BestKey, Best>, after: Map<BestKey, Best>) =
    (before.keys + after.keys)
        .map { BestChange(it, before[it], after[it]) }
        .filter { it.before != it.after }

/**
 * 変更が触れるもの。複数のモデルが同時に出した案の衝突を調べるために使う。
 *
 * Note: palimpsest のZone（つながっている範囲の全体）は使わない。選手とレースを
 * 結ぶとほぼ全部がつながり、どの案も衝突扱いになるため。レース全体も含めない。
 * 同じ大会の名寄せを並行して進められなくなる。
 */
sealed interface Touch {
    data class OfRow(val row: RowId) : Touch
    data class OfEntry(val race: RaceId, val bib: Int) : Touch
    data class OfAthlete(val athlete: AthleteId) : Touch

    /** 同じ名前の選手を2案が別々に登録すると重複になる。 */
    data class OfName(val name: NameKey) : Touch
}

fun World.touches(events: List<Event>): Set<Touch> = events.flatMap { touch(it) }.toSet()

private fun World.touch(event: Event): List<Touch> = when (event) {
    is Event.RowObserved -> touchRow(event.row) + Touch.OfEntry(event.content.race, event.content.bib) +
        listOfNotNull((event.content as? RowContent.Leg)?.let { Touch.OfName(rules.nameKey(it.runner.name)) })
    is Event.RowRetracted -> touchRow(event.row)
    is Event.RowRekeyed -> touchRow(event.from) + Touch.OfRow(event.to)
    is Event.AthleteRegistered -> listOf(Touch.OfAthlete(event.athlete), Touch.OfName(rules.nameKey(event.name)))
    is Event.MentionLinked -> touchRow(event.mention.row) + touchAthlete(event.athlete)
    is Event.MentionUnlinked -> touchRow(event.mention.row)
    is Event.AthletesMerged -> touchAthlete(event.from) + touchAthlete(event.into)
    is Event.MergeUndone -> touchAthlete(event.from)
}

private fun World.touchRow(row: RowId): List<Touch> =
    listOf(Touch.OfRow(row)) + mentionOf(row)?.let(links::get)?.let(::touchAthlete).orEmpty()

private fun World.touchAthlete(athlete: AthleteId): List<Touch> =
    listOf(Touch.OfAthlete(athlete), Touch.OfAthlete(canonical(athlete)))

/**
 * 2つの案が共通して触れるもの。
 *
 * 空なら、どちらを先に確定しても結果は同じ。空でなくても矛盾とは限らないが、
 * 見逃すより多めに拾う方を選び、人が見る。
 */
fun World.overlap(a: Proposal, b: Proposal): Set<Touch> = touches(a.events) intersect touches(b.events)
