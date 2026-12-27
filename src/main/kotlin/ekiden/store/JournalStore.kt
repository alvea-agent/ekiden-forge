package ekiden.store

import ekiden.domain.Outcome
import ekiden.domain.RowContent
import ekiden.domain.RowId
import ekiden.history.Command
import ekiden.history.Commit
import ekiden.history.CommitResult
import ekiden.history.History
import ekiden.history.Revision
import ekiden.history.Row
import ekiden.history.World
import kotlinx.serialization.json.Json
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement

/**
 * 履歴をPostgreSQLに置く。
 *
 * 正は`journal`表だけで、`leg_result`などの検索用の表は派生物。
 * 1つの確定と派生表の更新を同じトランザクションで行うので、読み手に途中の状態は見えない。
 *
 * Note: 確定のたびに履歴を全部読み、派生表も全部作り直す。増分更新は速いが、
 * 正しさの確認には結局「全再計算と一致するか」が要る。その基準になる実装を先に置いた。
 * 遅さを実測してから、この結果と照合する形で増分化する。
 */
class JournalStore(private val url: String, private val user: String, private val password: String) {
    fun migrate() = transaction { connection ->
        val sql = checkNotNull(javaClass.getResource("/schema.sql")).readText()
        connection.createStatement().use { it.execute(sql) }
    }

    fun load(): History = transaction(::read)

    /**
     * 最新の履歴を見て要求を作り、確定する。
     *
     * Note: [build]はロックを取った後に呼ぶ。先に作ると、待つ間に他の確定が入り、
     * 古い前提の要求になる。`EXCLUSIVE`は読み取りを妨げない。
     */
    fun commit(build: (History) -> Command): CommitResult = transaction { connection ->
        connection.createStatement().use { it.execute("LOCK TABLE journal IN EXCLUSIVE MODE") }
        val result = read(connection).let { it.commit(build(it)) }
        if (result is CommitResult.Committed) {
            insert(connection, result.history.commits.last())
            project(connection, result.history.current, result.revision)
        }
        result
    }

    /** 検索用の表を捨てて、履歴から作り直す。 */
    fun rebuild() = transaction { connection ->
        connection.createStatement().use { it.execute("LOCK TABLE journal IN EXCLUSIVE MODE") }
        read(connection).let { project(connection, it.current, it.head) }
    }

    fun <T> query(sql: String, bind: PreparedStatement.() -> Unit, read: (java.sql.ResultSet) -> T): List<T> =
        transaction { connection ->
            connection.prepareStatement(sql).use { statement ->
                statement.bind()
                statement.executeQuery().use { rows -> buildList { while (rows.next()) add(read(rows)) } }
            }
        }

    private fun read(connection: Connection): History {
        val sql = "SELECT revision, command FROM journal ORDER BY revision"
        val commits = connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                buildList {
                    while (rows.next()) {
                        val command = json.decodeFromString<Command>(rows.getString("command"))
                        add(Commit(Revision(rows.getInt("revision")), command))
                    }
                }
            }
        }
        return History.restore(commits)
    }

    private fun insert(connection: Connection, commit: Commit) {
        val sql = "INSERT INTO journal (revision, request_id, command) VALUES (?, ?, ?::jsonb)"
        connection.prepareStatement(sql).use {
            it.bindAll(commit.revision.number, commit.command.requestId, json.encodeToString(commit.command))
            it.executeUpdate()
        }
    }

    private fun project(connection: Connection, world: World, revision: Revision) {
        connection.createStatement().use { it.execute("DELETE FROM leg_result; DELETE FROM projected") }
        val sql = "INSERT INTO leg_result VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"
        connection.prepareStatement(sql).use { statement ->
            world.rows.forEach { (id, row) ->
                if (row.content is RowContent.Leg) {
                    statement.bindAll(*columns(world, id, row, row.content))
                    statement.addBatch()
                }
            }
            statement.executeBatch()
        }
        connection.prepareStatement("INSERT INTO projected (revision) VALUES (?)").use {
            it.bindAll(revision.number)
            it.executeUpdate()
        }
    }

    private fun columns(world: World, id: RowId, row: Row, leg: RowContent.Leg): Array<Any?> = arrayOf(
        id.value,
        leg.race.value,
        leg.bib,
        leg.discipline.leg,
        leg.discipline.decimeters,
        world.rules.display(leg.runner.name),
        world.rules.nameKey(leg.runner.name).value,
        leg.runner.kana,
        leg.runner.grade,
        leg.runner.team,
        leg.runner.area,
        leg.outcome::class.simpleName,
        (leg.outcome as? Outcome.Finished)?.time?.millis,
        world.mentionOf(id)?.let(world.links::get)?.let(world::canonical)?.value,
        row.source.page,
        row.source.documentSha256,
    )

    private fun <T> transaction(block: (Connection) -> T): T =
        DriverManager.getConnection(url, user, password).use { connection ->
            connection.autoCommit = false
            block(connection).also { connection.commit() }
        }

    private companion object {
        val json = Json { allowStructuredMapKeys = true }
    }
}

private fun PreparedStatement.bindAll(vararg values: Any?) =
    values.forEachIndexed { index, value -> setObject(index + 1, value) }
