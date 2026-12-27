package ekiden.history

import ekiden.domain.AthleteId
import ekiden.domain.Event
import ekiden.domain.MentionId
import ekiden.domain.RowContent
import ekiden.domain.RowId

/**
 * 確定を拒む理由。
 *
 * Note: 拒むのは、状態が矛盾するときだけ。「最高記録が変わる」といった影響は
 * [Preview]で知らせるだけで、拒む理由にはしない。混ぜると正しい訂正まで通らなくなる。
 */
enum class Rule {
    ROW_NOT_FOUND,
    ROW_ID_RETIRED,
    ROW_ID_TAKEN,
    MENTION_NOT_CURRENT,
    MENTION_NOT_A_RUNNER,
    ALREADY_LINKED,
    NOT_LINKED,
    ATHLETE_EXISTS,
    ATHLETE_NOT_FOUND,
    ATHLETE_MERGED,
    NOT_MERGED,
    MERGE_WITH_SELF,
    SAME_RACE_TWICE,
}

data class Violation(val index: Int, val event: Event, val rule: Rule)

sealed interface Applied {
    data class Ok(val world: World) : Applied
    data class Rejected(val violation: Violation) : Applied
}

/**
 * イベントを順に適用した新しい状態を返す。元の状態は変えない。
 *
 * 1つでも矛盾すれば全体を拒み、途中まで適用した状態は返さない。
 */
fun World.apply(events: List<Event>): Applied {
    val draft = Draft(this)
    events.forEachIndexed { index, event ->
        draft.check(event)?.let { return Applied.Rejected(Violation(index, event, it)) }
        draft.accept(event)
    }
    return Applied.Ok(draft.toWorld())
}

/** 適用中だけ使う書き換え可能な状態。外には出さず、最後に [World] へ固める。 */
private class Draft(private val base: World) {
    private val rows = base.rows.toMutableMap()
    private val retracted = base.retracted.toMutableMap()
    private val rekeyed = base.rekeyed.toMutableMap()
    private val athletes = base.athletes.toMutableMap()
    private val links = base.links.toMutableMap()
    private val merges = base.merges.toMutableMap()

    fun toWorld() = World(
        base.rules,
        rows.toMap(),
        retracted.toMap(),
        rekeyed.toMap(),
        athletes.toMap(),
        links.toMap(),
        merges.toMap(),
    )

    fun check(event: Event): Rule? = when (event) {
        is Event.RowObserved -> Rule.ROW_ID_RETIRED.takeIf { event.row in rekeyed }
        is Event.RowRetracted -> Rule.ROW_NOT_FOUND.takeIf { event.row !in rows }
        is Event.RowRekeyed -> checkRekey(event)
        is Event.AthleteRegistered -> Rule.ATHLETE_EXISTS.takeIf { event.athlete in athletes }
        is Event.MentionLinked -> checkLink(event)
        is Event.MentionUnlinked -> Rule.NOT_LINKED.takeIf { event.mention !in links }
        is Event.AthletesMerged -> checkMerge(event)
        is Event.MergeUndone -> Rule.NOT_MERGED.takeIf { event.from !in merges }
    }

    fun accept(event: Event) {
        when (event) {
            is Event.RowObserved -> observe(event)
            is Event.RowRetracted -> retract(event.row)
            is Event.RowRekeyed -> rekey(event)
            is Event.AthleteRegistered -> athletes[event.athlete] = event.name
            is Event.MentionLinked -> links[event.mention] = event.athlete
            is Event.MentionUnlinked -> links.remove(event.mention)
            is Event.AthletesMerged -> merges[event.from] = event.into
            is Event.MergeUndone -> merges.remove(event.from)
        }
    }

    private fun observe(event: Event.RowObserved) {
        val before = rows[event.row]
        val generation = when {
            before == null -> retracted.remove(event.row) ?: 0
            samePerson(before.content, event.content) -> before.generation
            else -> before.generation + 1
        }
        if (before != null && generation != before.generation) links.remove(MentionId(event.row, before.generation))
        rows[event.row] = Row(event.content, event.source, generation)
    }

    private fun retract(id: RowId) {
        val row = rows.remove(id) ?: return
        links.remove(MentionId(id, row.generation))
        retracted[id] = row.generation + 1
    }

    private fun checkRekey(event: Event.RowRekeyed) = when {
        event.from !in rows -> Rule.ROW_NOT_FOUND
        event.to in rows || event.to in retracted || event.to in rekeyed -> Rule.ROW_ID_TAKEN
        else -> null
    }

    private fun rekey(event: Event.RowRekeyed) {
        val row = rows.remove(event.from) ?: return
        rows[event.to] = row
        rekeyed[event.from] = event.to
        links.remove(MentionId(event.from, row.generation))?.let { links[MentionId(event.to, row.generation)] = it }
    }

    private fun checkLink(event: Event.MentionLinked): Rule? {
        val row = rows[event.mention.row]
        return when {
            row == null || row.generation != event.mention.generation -> Rule.MENTION_NOT_CURRENT
            row.content !is RowContent.Leg -> Rule.MENTION_NOT_A_RUNNER
            event.mention in links -> Rule.ALREADY_LINKED
            else -> checkAthlete(event.athlete)
                ?: Rule.SAME_RACE_TWICE.takeIf { row.content.race in racesOf(event.athlete) }
        }
    }

    private fun checkAthlete(athlete: AthleteId) = when (athlete) {
        !in athletes -> Rule.ATHLETE_NOT_FOUND
        in merges -> Rule.ATHLETE_MERGED
        else -> null
    }

    private fun checkMerge(event: Event.AthletesMerged) = when {
        event.from == event.into -> Rule.MERGE_WITH_SELF
        else -> checkAthlete(event.from) ?: checkAthlete(event.into)
            ?: Rule.SAME_RACE_TWICE.takeIf { racesOf(event.from).any(racesOf(event.into)::contains) }
    }

    /**
     * 選手が走ったレース。
     *
     * Note: 駅伝では1人が同じレースを2度走れない。同じ選手が2区間に現れたら
     * 名寄せの誤りが確実なので、モデルの提案であっても確定させない。
     */
    private fun racesOf(athlete: AthleteId) = links
        .filterValues { linked -> generateSequence(linked) { merges[it] }.last() == athlete }
        .keys.map { rows.getValue(it.row).content.race }.toSet()
}

/** 訂正の前後で同じ人の行か。タイムの訂正では名寄せを保ち、名前や学校が変われば外す。 */
private fun samePerson(a: RowContent, b: RowContent) = when (a) {
    is RowContent.Leg -> b is RowContent.Leg && a.runner == b.runner && a.race == b.race
    is RowContent.Team -> b is RowContent.Team
}
