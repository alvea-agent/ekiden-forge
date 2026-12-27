package ekiden.ingest

import ekiden.domain.Actor
import ekiden.domain.Event
import ekiden.domain.Rules
import ekiden.history.Command
import ekiden.history.History
import ekiden.history.World

val RELAY_PARSER = Actor.Program("relay-parser", "1")

/** 原本を読み、検算まで通ったものだけをイベントにする。 */
fun readRelay(pages: List<PageText>, source: RelaySource): Result<List<Event>> =
    when (val parsed = RelayParser.parse(pages)) {
        is Parsed.Failed -> Result.failure(RejectedDocument(parsed.problems))
        is Parsed.Ok -> parsed.races.flatMap(::check).let { problems ->
            if (problems.isEmpty()) Result.success(parsed.races.flatMap { it.toEvents(source) })
            else Result.failure(RejectedDocument(problems))
        }
    }

class RejectedDocument(val problems: List<Problem>) :
    Exception(problems.joinToString("\n", "原本を取り込めない:\n") { "  ${it.code} ${it.at} ${it.detail}" })

/**
 * 今の状態との差だけをイベントにする。
 *
 * Note: 訂正版のPDFから行が消えていれば取り消しにする。残すと、原本にない成績が
 * 生き続ける。対象は同じレースの行だけで、他の大会には触れない。
 *
 * Note: 読み取り器は移行前の行IDを作り続けるので、ここで今のIDに読み替える。
 * 読み替えないと、移行した大会の訂正版が「使えないID」として拒まれる。
 */
fun World.changesFrom(observed: List<Event>): List<Event> {
    val rows = observed.filterIsInstance<Event.RowObserved>().map { it.copy(row = currentId(it.row)) }
    val seen = rows.map { it.row }.toSet()
    val races = rows.map { it.content.race }.toSet()
    val gone = this.rows.filter { (id, row) -> row.content.race in races && id !in seen }.keys
    return rows.filter { this.rows[it.row]?.content != it.content } +
        gone.map { Event.RowRetracted(it, "新しい原本にない") }
}

/**
 * 取り込みの要求。
 *
 * Note: 要求IDは原本のハッシュと読み取り器の版から作る。同じPDFを何度取り込んでも
 * 1回になり、読み取り器を直したときは読み直せる。
 */
fun importCommand(history: History, observed: List<Event>, source: RelaySource) = Command(
    requestId = "import/${source.competition}/${source.documentSha256}/${RELAY_PARSER.version}",
    expected = history.head,
    by = RELAY_PARSER,
    rules = Rules.entries.last(),
    events = history.current.changesFrom(observed),
)
