package ekiden

import ekiden.domain.Rules
import ekiden.history.CommitResult
import ekiden.history.World
import ekiden.ingest.RelaySource
import ekiden.ingest.importCommand
import ekiden.ingest.readPdf
import ekiden.ingest.readRelay
import ekiden.store.JournalStore
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.system.exitProcess

private const val USAGE = """使い方:
  ekiden-forge import <大会ID> <コースID> <PDF>   記録PDFを検算して取り込む
  ekiden-forge find <名前>                        選手の区間記録を探す
  ekiden-forge status                             版と件数を見る
  ekiden-forge rebuild                            検索用の表を履歴から作り直す"""

fun main(args: Array<String>) {
    val store = JournalStore(
        env("EKIDEN_DB_URL", "jdbc:postgresql://127.0.0.1:5440/ekiden"),
        env("EKIDEN_DB_USER", "ekiden"),
        env("EKIDEN_DB_PASSWORD", "ekiden"),
    )
    store.migrate()
    val (command, rest) = (args.firstOrNull() ?: stop(USAGE)) to args.drop(1)
    when (command) {
        "import" -> rest.takeIf { it.size == IMPORT_ARGUMENTS }
            ?.let { (competition, course, pdf) -> import(store, competition, course, Path.of(pdf)) }
            ?: stop(USAGE)
        "find" -> find(store, rest.singleOrNull() ?: stop(USAGE))
        "status" -> status(store)
        "rebuild" -> store.rebuild()
        else -> stop(USAGE)
    }
}

private fun env(name: String, default: String) = System.getenv(name) ?: default

private fun stop(message: String): Nothing {
    System.err.println(message)
    exitProcess(1)
}

private fun import(store: JournalStore, competition: String, course: String, pdf: Path) {
    val source = RelaySource(competition, course, sha256(pdf))
    val observed = readRelay(readPdf(pdf), source).getOrElse { stop(it.message.orEmpty()) }
    val requestId = importCommand(store.load(), observed, source).requestId
    store.load().commits.find { it.command.requestId == requestId }?.let {
        println("取り込み済み（版${it.revision.number}）")
        return
    }
    when (val result = store.commit { importCommand(it, observed, source) }) {
        is CommitResult.Committed -> {
            println("版${result.revision.number}: ${result.history.commits.last().command.events.size}件を確定")
            warnUnknownGlyphs(result.history.current)
        }
        else -> stop("確定できない: $result")
    }
}

private fun find(store: JournalStore, name: String) {
    val key = Rules.entries.last().nameKey(name).value
    val sql = "SELECT * FROM leg_result WHERE name_key LIKE '%' || ? || '%' ORDER BY race, leg, time_ms LIMIT 50"
    store.query(sql, { setString(1, key) }) { row ->
        val seconds = row.getLong("time_ms") / MILLIS
        val time = "%d:%02d".format(seconds / MINUTE, seconds % MINUTE)
        "${row.getString("race")} ${row.getInt("leg")}区 $time ${row.getString("name")}(${row.getInt("grade")}) " +
            "${row.getString("team")} [p.${row.getInt("page")}]"
    }.ifEmpty { listOf("見つからない") }.forEach(::println)
}

private fun status(store: JournalStore) {
    val history = store.load()
    val world = history.current
    println("版${history.head.number} 行${world.rows.size} 選手${world.athletes.size} 未解決${world.unresolved.size}名")
    warnUnknownGlyphs(world)
}

private fun warnUnknownGlyphs(world: World) = world.unknownGlyphs.forEach { (glyph, rows) ->
    System.err.println("読めない外字 U+%04X: ${rows.joinToString { it.value }}".format(glyph.code))
}

private const val IMPORT_ARGUMENTS = 3
private const val MILLIS = 1000
private const val MINUTE = 60

private fun sha256(path: Path) = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path))
    .joinToString("") { "%02x".format(it) }
