package ekiden

import ekiden.domain.Actor
import ekiden.domain.AthleteId
import ekiden.domain.Basis
import ekiden.domain.Discipline
import ekiden.domain.Event
import ekiden.domain.Gender
import ekiden.domain.MentionId
import ekiden.domain.Outcome
import ekiden.domain.PrintedRunner
import ekiden.domain.RaceId
import ekiden.domain.RaceTime
import ekiden.domain.RowContent
import ekiden.domain.RowId
import ekiden.domain.Rules
import ekiden.domain.SourceRef
import ekiden.history.Command
import ekiden.history.CommitResult
import ekiden.history.History

val human = Actor.Person("reviewer")
val basis = Basis(human, "学校と学年が一致")
val leg1 = Discipline.RelayLeg("kyoto", Gender.WOMEN, 1, 60_000)

fun row(year: Int, bib: Int = 1, leg: Int = 1) = RowId("$year/$bib/leg$leg")

fun observed(
    year: Int,
    time: String,
    name: String = "吉田　例",
    bib: Int = 1,
    leg: Int = 1,
) = Event.RowObserved(
    row(year, bib, leg),
    RowContent.Leg(
        RaceId("$year"),
        bib,
        leg1,
        PrintedRunner(name, null, 1, "A高", null),
        Outcome.Finished(checkNotNull(RaceTime.parse(time))),
    ),
    SourceRef("doc$year", 1, 1),
)

fun athlete(id: String) = Event.AthleteRegistered(AthleteId(id), id)

fun link(row: RowId, athlete: String, generation: Int = 0) =
    Event.MentionLinked(MentionId(row, generation), AthleteId(athlete), basis)

/** 最新の版に続けて確定する。通らなければテストを失敗させる。 */
fun History.with(vararg events: Event): History {
    val command = Command("r${head.number}", head, human, Rules.V1, events.toList())
    return when (val result = commit(command)) {
        is CommitResult.Committed -> result.history
        else -> error("確定できない: $result")
    }
}

fun History.best(athlete: String) =
    current.bests.entries.find { it.key.athlete == AthleteId(athlete) }?.value?.time
