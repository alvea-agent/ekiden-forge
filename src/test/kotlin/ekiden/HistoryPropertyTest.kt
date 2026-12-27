package ekiden

import ekiden.domain.AthleteId
import ekiden.domain.Event
import ekiden.domain.MentionId
import ekiden.domain.Outcome
import ekiden.domain.RowContent
import ekiden.domain.RowId
import ekiden.domain.Rules
import ekiden.history.Applied
import ekiden.history.Proposal
import ekiden.history.Revision
import ekiden.history.World
import ekiden.history.apply
import ekiden.history.overlap
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlin.random.Random

private const val HISTORIES = 300
private const val STEPS = 40

/** 手で選んだ例では気づけない組み合わせを、乱数の履歴で調べる。種は固定し、失敗を再現できるようにする。 */
class HistoryPropertyTest : FunSpec({
    test("1件ずつ適用しても、履歴全体から作り直しても、最高記録の別計算とも一致する") {
        repeat(HISTORIES) { seed ->
            val (events, world) = randomHistory(Random(seed))
            World.project(events, Rules.V1) shouldBe world
            world.bests.map { (key, best) -> key.athlete to best.time.millis }.toMap() shouldBe slowBests(events)
        }
    }

    test("触れるものが重ならない2案は、どちらを先に適用しても同じ結果になる") {
        var independent = 0
        repeat(HISTORIES) { seed ->
            val random = Random(seed)
            val (_, world) = randomHistory(random)
            repeat(STEPS) {
                val a = Proposal(Revision(0), human, listOf(randomEvent(random, world)))
                val b = Proposal(Revision(0), human, listOf(randomEvent(random, world)))
                val valid = listOf(a, b).all { world.apply(it.events) is Applied.Ok }
                if (valid && world.overlap(a, b).isEmpty()) {
                    independent++
                    val ab = world.apply(a.events + b.events)
                    ab shouldBe world.apply(b.events + a.events)
                    (ab is Applied.Ok) shouldBe true
                }
            }
        }
        independent shouldBeGreaterThan HISTORIES
    }
})

private fun randomHistory(random: Random): Pair<List<Event>, World> {
    var world = World.empty(Rules.V1)
    val accepted = buildList {
        repeat(STEPS) {
            val event = randomEvent(random, world)
            (world.apply(listOf(event)) as? Applied.Ok)?.let {
                world = it.world
                add(event)
            }
        }
    }
    return accepted to world
}

private fun randomEvent(random: Random, world: World): Event {
    val year = random.nextInt(2020, 2024)
    val bib = random.nextInt(1, 4)
    val id = row(year, bib)
    fun someone() = AthleteId("p${random.nextInt(4)}")
    val mention = world.mentionOf(id) ?: MentionId(id, 0)
    return when (random.nextInt(9)) {
        0, 1 -> observed(year, "19:${random.nextInt(10, 60)}", listOf("甲", "乙").random(random), bib)
        2 -> Event.RowRetracted(id, "x")
        3 -> athlete(someone().value)
        4, 5 -> Event.MentionLinked(mention, someone(), basis)
        6 -> Event.MentionUnlinked(mention, "x")
        7 -> Event.AthletesMerged(someone(), someone(), basis)
        else -> Event.MergeUndone(someone(), "x")
    }
}

/**
 * 最高記録を、本体とは別の素朴なやり方で求める。
 *
 * Note: 本体の関数を呼ばない。同じ誤りを共有すると照合にならないため。
 */
private fun slowBests(events: List<Event>): Map<AthleteId, Long> {
    val content = mutableMapOf<RowId, RowContent.Leg>()
    val owner = mutableMapOf<RowId, AthleteId>()
    val into = mutableMapOf<AthleteId, AthleteId>()
    events.forEach { event ->
        when (event) {
            is Event.RowObserved -> {
                val leg = event.content as RowContent.Leg
                if (content[event.row]?.runner != leg.runner) owner -= event.row
                content[event.row] = leg
            }
            is Event.RowRetracted -> {
                content -= event.row
                owner -= event.row
            }
            is Event.MentionLinked -> owner[event.mention.row] = event.athlete
            is Event.MentionUnlinked -> owner -= event.mention.row
            is Event.AthletesMerged -> into[event.from] = event.into
            is Event.MergeUndone -> into -= event.from
            is Event.AthleteRegistered, is Event.RowRekeyed -> Unit
        }
    }
    val best = mutableMapOf<AthleteId, Long>()
    owner.forEach { (row, linked) ->
        var person = linked
        while (person in into) person = into.getValue(person)
        val time = (content.getValue(row).outcome as Outcome.Finished).time.millis
        best[person] = minOf(best[person] ?: Long.MAX_VALUE, time)
    }
    return best
}
