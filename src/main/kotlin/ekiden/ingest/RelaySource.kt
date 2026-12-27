package ekiden.ingest

import ekiden.domain.Discipline
import ekiden.domain.Event
import ekiden.domain.Outcome
import ekiden.domain.PrintedRunner
import ekiden.domain.RaceId
import ekiden.domain.RowContent
import ekiden.domain.RowId
import ekiden.domain.SourceRef

/** どの大会の、どの原本か。 */
data class RelaySource(val competition: String, val course: String, val documentSha256: String)

/** 行IDは紙面の行番号ではなく「レース・番号・区間」から作る。読み取り方や原本の版が変わっても同じIDになる。 */
fun RelayRace.toEvents(source: RelaySource): List<Event> {
    val race = RaceId("${source.competition}/${gender.name.lowercase()}")
    return teams.flatMap { team -> teamEvents(race, team, source) }
}

private fun RelayRace.teamEvents(race: RaceId, team: TeamEntry, source: RelaySource): List<Event> {
    val total = Event.RowObserved(
        RowId("${race.value}/${team.bib}/total"),
        RowContent.Team(race, team.bib, team.team, team.area, Outcome.Finished(team.total)),
        source.at(team.at),
    )
    return listOf(total) + team.legs.zip(legs) { entry, spec ->
        Event.RowObserved(
            RowId("${race.value}/${team.bib}/leg${spec.number}"),
            RowContent.Leg(
                race = race,
                bib = team.bib,
                discipline = Discipline.RelayLeg(source.course, gender, spec.number, spec.decimeters),
                runner = PrintedRunner(entry.name, entry.kana, entry.grade, team.team, team.area),
                outcome = Outcome.Finished(entry.time),
            ),
            source.at(entry.at),
        )
    }
}

private fun RelaySource.at(position: Position) = SourceRef(documentSha256, position.page, position.line)
