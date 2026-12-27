package ekiden.domain

import kotlinx.serialization.Serializable

/**
 * だれが判断したか。
 *
 * Note: モデルは同じ入力でも違う答えを返しうる。履歴の再生中に呼び直すと過去の版を
 * 再現できないので、出力をイベントとして記録し、モデル名とプロンプトの版を残す。
 */
@Serializable
sealed interface Actor {
    @Serializable
    data class Person(val name: String) : Actor

    @Serializable
    data class Program(val name: String, val version: String) : Actor

    @Serializable
    data class Model(val name: String, val promptVersion: String) : Actor
}

/** 名寄せの根拠。後から「なぜ同一人物としたか」を見直すために必須とする。 */
@Serializable
data class Basis(val by: Actor, val reason: String)

/**
 * 確定した事実の最小単位。履歴に追記するだけで、書き換えも削除もしない。
 *
 * 訂正や取り消しも新しいイベントで表す。これで「ある時点で何を正しいと考えていたか」を
 * いつでも再現できる。
 *
 * Note: 保存済みの履歴を読むため、既存のイベントの意味や項目名は変えない。必要なら種類を足す。
 */
@Serializable
sealed interface Event {
    /** 原本から行を読んだ。同じ行IDなら訂正になる。タイムだけの訂正なら名寄せは残る。 */
    @Serializable
    data class RowObserved(val row: RowId, val content: RowContent, val source: SourceRef) : Event

    @Serializable
    data class RowRetracted(val row: RowId, val reason: String) : Event

    /** 行IDの作り方を変えた。名寄せは新しいIDへ引き継ぐ。 */
    @Serializable
    data class RowRekeyed(val from: RowId, val to: RowId) : Event

    @Serializable
    data class AthleteRegistered(val athlete: AthleteId, val name: String) : Event

    @Serializable
    data class MentionLinked(val mention: MentionId, val athlete: AthleteId, val basis: Basis) : Event

    @Serializable
    data class MentionUnlinked(val mention: MentionId, val reason: String) : Event

    /**
     * 登録済みの2人が同一人物だった。
     *
     * Note: 名寄せの明細を [into] へ書き換えない。書き換えると、どの成績がどちらの
     * ものだったかが失われ、統合が誤りだったときに分けられなくなる。
     */
    @Serializable
    data class AthletesMerged(val from: AthleteId, val into: AthleteId, val basis: Basis) : Event

    @Serializable
    data class MergeUndone(val from: AthleteId, val reason: String) : Event
}
