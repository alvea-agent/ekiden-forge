package ekiden

import ekiden.domain.Rules
import ekiden.history.Command
import ekiden.history.CommitResult
import ekiden.history.Revision
import ekiden.store.JournalStore
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.sql.DriverManager
import java.sql.SQLException

/**
 * Note: 空の専用DBを `EKIDEN_TEST_DB_URL` で渡したときだけ動く。
 * 本番のDBを誤って消さないよう、既定の接続先は持たない。
 */
class JournalStoreTest : FunSpec({
    val url = System.getenv("EKIDEN_TEST_DB_URL")

    test("保存して読み戻し、検索用の表も同じ版になる").config(enabled = url != null) {
        val direct = DriverManager.getConnection(url, "ekiden", "ekiden")
        direct.createStatement().use { it.execute("DROP TABLE IF EXISTS journal, leg_result, projected") }
        val store = JournalStore(url, "ekiden", "ekiden").apply { migrate() }

        val command = Command("x", Revision(0), human, Rules.V1, listOf(observed(2026, "19:30", "\uE00B田　例")))
        val saved = store.commit { command }.shouldBeInstanceOf<CommitResult.Committed>().history
        store.load().current shouldBe saved.current
        store.commit { command } shouldBe CommitResult.AlreadyCommitted(Revision(1))

        fun names() = store.query("SELECT name FROM leg_result", {}) { it.getString(1) }
        names() shouldBe listOf("𠮷田　例")
        direct.createStatement().use { it.execute("DELETE FROM leg_result") }
        store.rebuild()
        names() shouldBe listOf("𠮷田　例")

        shouldThrow<SQLException> { direct.createStatement().use { it.execute("DELETE FROM journal") } }
        direct.close()
    }
})
