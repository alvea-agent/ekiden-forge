package ekiden

import ekiden.domain.AthleteId
import ekiden.domain.Event
import ekiden.domain.MentionId
import ekiden.domain.NameKey
import ekiden.domain.RaceTime
import ekiden.domain.RowId
import ekiden.domain.Rules
import ekiden.history.Command
import ekiden.history.CommitResult
import ekiden.history.History
import ekiden.history.Preview
import ekiden.history.Proposal
import ekiden.history.Revision
import ekiden.history.Rule
import ekiden.history.overlap
import ekiden.history.preview
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

class HistoryTest : FunSpec({
    val twoYears = History.empty.with(observed(2025, "20:00"), observed(2026, "19:30"))
    val linked = twoYears.with(athlete("a"), link(row(2025), "a"), link(row(2026), "a"))

    test("名寄せの前でも取り込め、未解決として名前で引ける") {
        twoYears.current.bests.shouldBeEmpty()
        twoYears.current.unresolved[NameKey("吉田例")]?.size shouldBe 2
    }

    test("名寄せすると最高記録に反映され、根拠の行が分かる") {
        linked.best("a") shouldBe RaceTime.parse("19:30")
        linked.current.bests.values.single().rows shouldBe setOf(row(2026))
    }

    test("最高記録の行が消えると、次点に戻る") {
        linked.with(Event.RowRetracted(row(2026), "失格")).best("a") shouldBe RaceTime.parse("20:00")
    }

    test("タイムだけの訂正では名寄せを保つ") {
        linked.with(observed(2026, "19:40")).best("a") shouldBe RaceTime.parse("19:40")
    }

    test("書かれた人が変わる訂正では名寄せを外す") {
        val corrected = linked.with(observed(2026, "19:30", name = "吉川　例"))
        corrected.best("a") shouldBe RaceTime.parse("20:00")
        corrected.current.mentionOf(row(2026)) shouldBe MentionId(row(2026), 1)
    }

    test("取り消した行が同じ内容で復活しても、古い名寄せは戻らない") {
        val revived = linked.with(Event.RowRetracted(row(2026), "確認中")).with(observed(2026, "19:30"))
        revived.best("a") shouldBe RaceTime.parse("20:00")
        revived.with(link(row(2026), "a", generation = 1)).best("a") shouldBe RaceTime.parse("19:30")
    }

    test("統合すると記録が合わさり、取り消すと元の2人に戻る") {
        val apart = twoYears.with(athlete("a"), athlete("b"), link(row(2025), "a"), link(row(2026), "b"))
        val merged = apart.with(Event.AthletesMerged(AthleteId("a"), AthleteId("b"), basis))
        merged.best("b") shouldBe RaceTime.parse("19:30")
        merged.best("a").shouldBeNull()

        val undone = merged.with(Event.MergeUndone(AthleteId("a"), "同姓同名だった"))
        undone.current.bests shouldBe apart.current.bests
    }

    test("過去の版は、後の訂正に影響されず再現できる") {
        val later = linked.with(observed(2026, "18:00")).with(Event.RowRetracted(row(2025), "誤り"))
        later.worldAt(linked.head) shouldBe linked.current
        later.worldAt(Revision(0)).rows.shouldBeEmpty()
        shouldThrow<IllegalArgumentException> { later.worldAt(Revision(99)) }
    }

    test("行IDの作り方を変えても名寄せは残り、古いIDは使えない") {
        val moved = linked.with(Event.RowRekeyed(row(2026), RowId("v2/2026")))
        moved.best("a") shouldBe RaceTime.parse("19:30")
        moved.refusal(observed(2026, "19:30")) shouldBe Rule.ROW_ID_RETIRED
    }

    test("同じ選手を同じレースの2区間に結べない") {
        val history = History.empty.with(observed(2026, "19:30"), observed(2026, "9:30", leg = 2), athlete("a"))
            .with(link(row(2026), "a"))
        history.refusal(link(row(2026, leg = 2), "a")) shouldBe Rule.SAME_RACE_TWICE
    }

    test("再送は1回だけ確定し、古い前提と要求IDの使い回しは拒む") {
        val command = Command("x", Revision(0), human, Rules.V1, listOf(observed(2025, "20:00")))
        val history = History.empty.commit(command).shouldBeInstanceOf<CommitResult.Committed>().history

        history.commit(command) shouldBe CommitResult.AlreadyCommitted(Revision(1))
        history.commit(command.copy(events = emptyList())) shouldBe CommitResult.RequestReused(Revision(1))
        history.commit(command.copy(requestId = "y")) shouldBe CommitResult.Stale(Revision(1))
    }

    test("確定後に渡した列を変えても、履歴は変わらない") {
        val events = mutableListOf<Event>(observed(2025, "20:00"))
        val result = History.empty.commit(Command("x", Revision(0), human, Rules.V1, events))
        events.clear()
        result.shouldBeInstanceOf<CommitResult.Committed>().history.commits.single().command.events.size shouldBe 1
    }

    test("保存した履歴に欠番があれば読み戻さない") {
        shouldThrow<IllegalStateException> { History.restore(linked.commits.drop(1)) }
        History.restore(linked.commits).current shouldBe linked.current
    }

    test("2つの案を、本体を変えずに比べられる") {
        val base = twoYears.with(athlete("a"))
        val first = Proposal(base.head, human, listOf(link(row(2025), "a")))
        val second = Proposal(base.head, human, listOf(link(row(2026), "a")))

        fun after(vararg p: Proposal) = base.current.preview(*p).shouldBeInstanceOf<Preview.Applicable>()
            .bestChanges.single().after?.time
        after(first) shouldBe RaceTime.parse("20:00")
        after(second) shouldBe RaceTime.parse("19:30")
        after(first, second) shouldBe RaceTime.parse("19:30")
        base.current.links.shouldBeEmpty()
    }

    test("同じ選手に触れる案は衝突とし、別の選手なら独立とする") {
        val base = twoYears.with(athlete("a"), athlete("b"))
        fun proposal(year: Int, to: String) = Proposal(base.head, human, listOf(link(row(year), to)))

        base.current.overlap(proposal(2025, "a"), proposal(2026, "a")).shouldNotBeEmpty()
        base.current.overlap(proposal(2025, "a"), proposal(2026, "b")).shouldBeEmpty()
    }

    test("統合済みの選手に別々の名前で触れる案も、衝突とする") {
        val sameRace = History.empty.with(observed(2026, "19:30"), observed(2026, "9:30", leg = 2))
        val base = sameRace.with(athlete("a"), athlete("b"), link(row(2026), "a"))
            .with(Event.AthletesMerged(AthleteId("a"), AthleteId("b"), basis))
        // aの1区を外す案と、bを2区に結ぶ案。先に外さないと「同じレースに2度」で拒まれる。
        val unlink = Proposal(base.head, human, listOf(Event.MentionUnlinked(MentionId(row(2026), 0), "誤り")))
        val relink = Proposal(base.head, human, listOf(link(row(2026, leg = 2), "b")))

        base.current.preview(unlink, relink).shouldBeInstanceOf<Preview.Applicable>()
        base.current.preview(relink, unlink).shouldBeInstanceOf<Preview.Rejected>()
        base.current.overlap(unlink, relink).shouldNotBeEmpty()
    }

    test("外字は表示で直し、異体字は検索の鍵で揃える") {
        Rules.V1.display("\uE00B田　例") shouldBe "𠮷田　例"
        Rules.V1.nameKey("\uE00B田　例") shouldBe Rules.V1.nameKey("吉田 例")
        Rules.V1.unknownGlyphs("\uE999田") shouldBe listOf('\uE999')
        History.empty.with(observed(2026, "19:30", "\uE999田　例")).current.unknownGlyphs shouldBe
            mapOf('\uE999' to setOf(row(2026)))
    }
})

private fun History.refusal(event: Event): Rule {
    val result = commit(Command("refused", head, human, Rules.V1, listOf(event)))
    return result.shouldBeInstanceOf<CommitResult.Invalid>().violation.rule
}
