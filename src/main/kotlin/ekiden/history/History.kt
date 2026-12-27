package ekiden.history

import ekiden.domain.Actor
import ekiden.domain.Event
import ekiden.domain.Rules
import kotlinx.serialization.Serializable

/**
 * 確定した版の番号。0は空の状態。
 *
 * Note: 実際に確定した版だけを指す。仮の変更には番号を振らない。
 */
@Serializable
@JvmInline
value class Revision(val number: Int) : Comparable<Revision> {
    override fun compareTo(other: Revision) = number.compareTo(other.number)
    fun next() = Revision(number + 1)
}

/**
 * 確定の要求。
 *
 * @property requestId 同じ要求の再送を見分ける。応答が届かず送り直しても二重に確定しない。
 * @property expected 要求を作ったときに見ていた版。先に別の変更が確定していれば拒む。
 *   古い前提の変更を黙って最新へ付け替えると、相手の変更を消しかねない。
 * @property rules データと規則を1つの版に束ねる。片方だけでは結果を再現できない。
 */
@Serializable
data class Command(
    val requestId: String,
    val expected: Revision,
    val by: Actor,
    val rules: Rules,
    val events: List<Event>,
)

@Serializable
data class Commit(val revision: Revision, val command: Command)

sealed interface CommitResult {
    data class Committed(val history: History, val revision: Revision) : CommitResult
    data class AlreadyCommitted(val revision: Revision) : CommitResult
    data class RequestReused(val revision: Revision) : CommitResult
    data class Stale(val head: Revision) : CommitResult
    data class Invalid(val violation: Violation) : CommitResult
}

/**
 * 追記だけの履歴。これが正で、[World]はいつでも捨てて作り直せる。
 *
 * 設計は palimpsest のデータ層（RFC 0004）を土台にしている。
 *
 * Note: 受け取ったイベントの列は写し取って固定する。呼び出し元が後から列を変えると、
 * 確定済みの過去が変わってしまう。
 */
class History internal constructor(private val log: List<Commit>, val current: World) {
    val head: Revision get() = Revision(log.size)
    val commits: List<Commit> get() = log

    fun commit(command: Command): CommitResult {
        val sent = log.find { it.command.requestId == command.requestId }
        return when {
            sent != null && sent.command == command -> CommitResult.AlreadyCommitted(sent.revision)
            sent != null -> CommitResult.RequestReused(sent.revision)
            command.expected != head -> CommitResult.Stale(head)
            else -> append(command)
        }
    }

    private fun append(command: Command): CommitResult {
        val base = if (command.rules == current.rules) current else World.project(allEvents(), command.rules)
        return when (val applied = base.apply(command.events)) {
            is Applied.Rejected -> CommitResult.Invalid(applied.violation)
            is Applied.Ok -> {
                val frozen = command.copy(events = java.util.List.copyOf(command.events))
                val next = java.util.List.copyOf(log + Commit(head.next(), frozen))
                CommitResult.Committed(History(next, applied.world), head.next())
            }
        }
    }

    /** 指定した版を、当時の規則で厳密に再現する。存在しない版は末尾に丸めず失敗する。 */
    fun worldAt(revision: Revision): World {
        require(revision.number in 0..log.size) { "存在しない版: ${revision.number}（最新は${log.size}）" }
        val upTo = log.take(revision.number)
        return World.project(upTo.flatMap { it.command.events }, upTo.lastOrNull()?.command?.rules ?: Rules.V1)
    }

    private fun allEvents() = log.flatMap { it.command.events }

    companion object {
        val empty = History(emptyList(), World.empty(Rules.V1))

        /** 保存された履歴を検証しながら読み戻す。欠番や不正があれば止まる。 */
        fun restore(commits: List<Commit>): History = commits.fold(empty) { history, commit ->
            check(commit.revision == history.head.next()) { "履歴の欠番: ${commit.revision}" }
            when (val result = history.commit(commit.command)) {
                is CommitResult.Committed -> result.history
                else -> error("履歴が壊れている: ${commit.revision} $result")
            }
        }
    }
}
