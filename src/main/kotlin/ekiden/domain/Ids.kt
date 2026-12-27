package ekiden.domain

import kotlinx.serialization.Serializable

@Serializable
@JvmInline
value class RaceId(val value: String)

/**
 * 紙面上の1行を指すID。「レース・番号・区間」から作る。
 *
 * Note: PDFの行番号は使わない。読み取り方を直しただけで番号がずれ、名寄せが全部外れるため。
 * 作り方を変えるときは [Event.RowRekeyed] で移行し、古いIDは再利用しない。
 * 再利用すると、過去の名寄せが別の行に付いてしまう。
 */
@Serializable
@JvmInline
value class RowId(val value: String)

/** 実在の選手。名前や学校が同じでも、それだけでは同一人物としない。 */
@Serializable
@JvmInline
value class AthleteId(val value: String)

/**
 * 紙面上の選手。実在の選手([AthleteId])とは別物として扱う。
 *
 * 成績に実在の選手IDを直接書くと、同姓同名の判断を保留したまま取り込めず、
 * 誤った名寄せを後から解くこともできない。そこで成績は紙面上の選手だけを指し、
 * 実在の選手との対応は [Event.MentionLinked] に分けて持つ。
 *
 * Note: [generation]は、行が取り消されるか、書かれた人が変わると進む。
 * 名寄せは「そのとき書かれていた人」への判断なので、行が復活しても自動では引き継がない。
 */
@Serializable
data class MentionId(val row: RowId, val generation: Int)
