package ekiden

import ekiden.domain.Event
import ekiden.domain.RowContent
import ekiden.domain.RowId
import ekiden.history.History
import ekiden.ingest.PageText
import ekiden.ingest.Parsed
import ekiden.ingest.ProblemCode
import ekiden.ingest.RejectedDocument
import ekiden.ingest.RelayParser
import ekiden.ingest.RelaySource
import ekiden.ingest.changesFrom
import ekiden.ingest.importCommand
import ekiden.ingest.readPdf
import ekiden.ingest.readRelay
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.nio.file.Files
import java.nio.file.Path

private val source = RelaySource("test", "kyoto", "sha")

/** 実物と同じ並びの架空の記録。実在の高校生の名前は公開リポジトリに置かない。 */
private const val TABLE = """
女子 駅伝
総合成績
順位 ﾅﾝﾊﾞｰ タイム チーム
第 １ 区
(   6.0km  )
第 ２ 区
( 4.0975km )
 記録　保持
 甲高(17)
   18:52
1

7

31:52
NGR

甲高
東　京
架空　一子(3)
ｶｸｳ ｲﾁｺ
(  1)    19:17
(  1)    19:17
架空　二子(1)
ｶｸｳ ﾆｺ
(  1)    31:52
(  1) =  12:35
2

9

32:11

乙高
大　阪
仮名　三子(2)
ｶﾅ ﾐﾂｺ
(  2)    19:18
(  2)    19:18
ﾃｽﾄ ﾖﾝｺ(2)
ﾃｽﾄ ﾖﾝｺ
(  2)    32:11
(  2)    12:53
凡例 NGR:大会新記録
"""

private fun legList(leg: Char, vararg rows: String) =
    (listOf("チーム順リスト／区間リスト", " 　 第 $leg 区    (   6.0km  )", "---- ----") + rows + "凡例 =SR:区間タイ記録")
        .joinToString("\n")

private val first = legList(
    '１',
    "  1 7 19:17 甲高 東　京   1 7 19:17 甲高 架空　一子(3)",
    "  2 9 19:18 乙高 大　阪   2 9 19:18 乙高 仮名　三子(2)",
)
private val second = legList(
    '２',
    "  1 7 31:52 甲高 東　京 NGR   1 7 12:35 甲高 架空　二子(1) =SR",
    "  2 9 32:11 乙高 大　阪   2 9 12:53 乙高 ﾃｽﾄ ﾖﾝｺ(2)",
)

private fun pages(vararg texts: String) = texts.mapIndexed { i, text -> PageText(i + 1, text.lines()) }

private fun codes(vararg texts: String) = readRelay(pages(*texts), source).exceptionOrNull()
    .shouldBeInstanceOf<RejectedDocument>().problems.map { it.code }

class RelayParserTest : FunSpec({
    test("総合成績と区間リストが一致する記録を読む") {
        val events = readRelay(pages(TABLE, first, second), source).getOrThrow()
        events.size shouldBe 6
        val leg = events.filterIsInstance<Event.RowObserved>()[2].content.shouldBeInstanceOf<RowContent.Leg>()
        leg.runner.name shouldBe "架空　二子"
        leg.discipline.decimeters shouldBe 40_975
    }

    test("区間タイムの読み違いは合計で見つかる") {
        codes(TABLE.replace("12:35", "12:36"), first, second) shouldContain ProblemCode.CUMULATIVE_MISMATCH
    }

    test("総合タイムの読み違いを見つける") {
        codes(TABLE.replaceFirst("31:52", "31:53"), first, second) shouldContain ProblemCode.TOTAL_MISMATCH
    }

    test("名前の読み違いは、もう一つの表との違いで見つかる") {
        codes(TABLE.replace("仮名　三子", "仮名　二子"), first, second) shouldContain ProblemCode.LISTS_DISAGREE
    }

    test("区間リストの行が足りなければ取り込まない") {
        codes(TABLE, first) shouldContain ProblemCode.MISSING_IN_LIST
    }

    test("行が欠けてずれたら、読み飛ばさず失敗にする") {
        val broken = TABLE.replaceFirst("ｶｸｳ ｲﾁｺ\n", "")
        RelayParser.parse(pages(broken, first, second)).shouldBeInstanceOf<Parsed.Failed>()
    }

    test("同じ記録の再取り込みは変更なし、消えた行は取り消しになる") {
        val events = readRelay(pages(TABLE, first, second), source).getOrThrow()
        val history = History.empty.with(*events.toTypedArray())
        importCommand(history, events, source).events.shouldBeEmpty()
        history.current.changesFrom(events.drop(1)) shouldBe
            listOf(Event.RowRetracted((events.first() as Event.RowObserved).row, "新しい原本にない"))
    }

    test("行IDを移行した後でも、同じ大会の訂正版を取り込める") {
        val events = readRelay(pages(TABLE, first, second), source).getOrThrow()
        val old = (events[1] as Event.RowObserved).row
        val moved = History.empty.with(*events.toTypedArray()).with(Event.RowRekeyed(old, RowId("v2/x")))
        importCommand(moved, events, source).events.shouldBeEmpty()

        val renamed = listOf(TABLE, first, second).map { it.replace("架空　一子", "架空　壱子") }.toTypedArray()
        val corrected = readRelay(pages(*renamed), source).getOrThrow()
        val change = importCommand(moved, corrected, source).events.single()
        change.shouldBeInstanceOf<Event.RowObserved>().row shouldBe RowId("v2/x")
        moved.with(change)
    }

    // Note: 実物のPDFは公開リポジトリに置けないので、手元にあるときだけ動かす。
    val real = Path.of("data/raw/jaaf-2079-7.pdf")
    test("2026年の全国高校駅伝を全件読む").config(enabled = Files.exists(real)) {
        val events = readRelay(readPdf(real), source).getOrThrow().filterIsInstance<Event.RowObserved>()
        events.count { it.content is RowContent.Team } shouldBe 116
        events.count { it.content is RowContent.Leg } shouldBe 696
    }
})
