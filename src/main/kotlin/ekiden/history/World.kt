package ekiden.history

import ekiden.domain.AthleteId
import ekiden.domain.Discipline
import ekiden.domain.Event
import ekiden.domain.MentionId
import ekiden.domain.NameKey
import ekiden.domain.Outcome
import ekiden.domain.RaceTime
import ekiden.domain.RowContent
import ekiden.domain.RowId
import ekiden.domain.Rules
import ekiden.domain.SourceRef

data class Row(val content: RowContent, val source: SourceRef, val generation: Int)

/** 最高記録と、その根拠になった行。同タイムなら複数になる。 */
data class Best(val time: RaceTime, val rows: Set<RowId>)

data class BestKey(val athlete: AthleteId, val discipline: Discipline)

/**
 * ある版の状態。[Event]の列と[Rules]だけから決まる派生物で、正ではない。
 *
 * Note: DBや時計に触れない純粋な値にしている。同じ履歴から必ず同じ状態になることと、
 * 仮の変更を試しても本体に影響しないことが、この前提で成り立つ。
 */
@ConsistentCopyVisibility
data class World internal constructor(
    val rules: Rules,
    val rows: Map<RowId, Row>,
    /** 取り消された行の、次に使う世代。行が復活しても古い名寄せを付けないために覚えておく。 */
    val retracted: Map<RowId, Int>,
    /** 移行済みで、もう使えない行ID。 */
    val rekeyed: Map<RowId, RowId>,
    val athletes: Map<AthleteId, String>,
    /** 名寄せの明細。統合されても書き換えない。 */
    val links: Map<MentionId, AthleteId>,
    val merges: Map<AthleteId, AthleteId>,
) {
    fun canonical(athlete: AthleteId): AthleteId = generateSequence(athlete) { merges[it] }.last()

    /** 移行を最後までたどった、今の行ID。移行していなければそのまま返す。 */
    fun currentId(row: RowId): RowId = generateSequence(row) { rekeyed[it] }.last()

    fun mentionOf(row: RowId): MentionId? = rows[row]?.let { MentionId(row, it.generation) }

    /**
     * 読み替え表にない外字と、それが出てくる行。
     *
     * Note: 取り込みは止めない。原文は残っているので、読み替え表の新しい版を足せば直せる。
     */
    val unknownGlyphs: Map<Char, Set<RowId>> by lazy {
        rows.entries
            .flatMap { (id, row) ->
                val name = (row.content as? RowContent.Leg)?.runner?.name.orEmpty()
                rules.unknownGlyphs(name).map { it to id }
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, ids) -> ids.toSet() }
    }

    /**
     * まだ誰か決まっていない紙面上の選手を、名前の鍵で引く索引。
     *
     * Note: 選手が後から登録されたとき、影響する行だけを見直すために使う。
     * 「対応が見つからなかった」ことも、後の登録で結果が変わる依存の一つ。
     */
    val unresolved: Map<NameKey, Set<MentionId>> by lazy {
        rows.entries
            .mapNotNull { (id, row) ->
                val mention = MentionId(id, row.generation)
                (row.content as? RowContent.Leg)?.takeIf { mention !in links }
                    ?.let { rules.nameKey(it.runner.name) to mention }
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, mentions) -> mentions.toSet() }
    }

    /**
     * 選手・種目ごとの最高記録。
     *
     * Note: 最小値は引き算で直せない。最高記録の行が取り消されたとき、次点が何かは
     * 元の明細を見ないと分からない。そこで残った明細から毎回求める。
     */
    val bests: Map<BestKey, Best> by lazy {
        links.entries
            .mapNotNull { (mention, athlete) -> finishedLeg(mention.row, athlete) }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, marks) ->
                val time = marks.minOf { it.second }
                Best(time, marks.filter { it.second == time }.map { it.first }.toSet())
            }
    }

    private fun finishedLeg(id: RowId, athlete: AthleteId): Pair<BestKey, Pair<RowId, RaceTime>>? {
        val leg = rows.getValue(id).content as? RowContent.Leg
        val outcome = leg?.outcome as? Outcome.Finished
        return outcome?.let { BestKey(canonical(athlete), leg.discipline) to (id to it.time) }
    }

    companion object {
        fun empty(rules: Rules) =
            World(rules, emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap())

        /** 履歴だけから状態を作る。不正なイベントが混じっていれば止まる。 */
        fun project(events: List<Event>, rules: Rules): World = when (val result = empty(rules).apply(events)) {
            is Applied.Ok -> result.world
            is Applied.Rejected -> error("履歴が壊れている: ${result.violation}")
        }
    }
}
