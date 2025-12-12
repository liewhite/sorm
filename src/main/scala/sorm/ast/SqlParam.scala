package sorm.ast

import java.time.{LocalDate, LocalTime, LocalDateTime, OffsetDateTime}

/** SQL 参数的类型安全表示
  *
  * 所有传递给 JDBC PreparedStatement 的参数都必须是 SqlParam 的实例。
  * 这确保了：
  * 1. 编译期类型安全 - 只有支持的类型才能成为 SQL 参数
  * 2. 穷尽性检查 - 模式匹配必须处理所有情况
  * 3. 自文档化 - 明确列出所有支持的类型
  */
sealed trait SqlParam

object SqlParam {
  // ========== 基本类型 ==========
  case class IntP(value: Int) extends SqlParam
  case class LongP(value: Long) extends SqlParam
  case class ShortP(value: Short) extends SqlParam
  case class ByteP(value: Byte) extends SqlParam
  case class FloatP(value: Float) extends SqlParam
  case class DoubleP(value: Double) extends SqlParam
  case class BooleanP(value: Boolean) extends SqlParam
  case class StringP(value: String) extends SqlParam

  // ========== 大数类型 ==========
  case class BigDecimalP(value: java.math.BigDecimal) extends SqlParam

  // ========== 时间类型 ==========
  case class LocalDateP(value: LocalDate) extends SqlParam
  case class LocalTimeP(value: LocalTime) extends SqlParam
  case class LocalDateTimeP(value: LocalDateTime) extends SqlParam
  case class TimestampP(value: java.sql.Timestamp) extends SqlParam
  case class OffsetDateTimeP(value: OffsetDateTime) extends SqlParam

  // ========== 二进制类型 ==========
  case class BytesP(value: Array[Byte]) extends SqlParam

  // ========== 空值 ==========
  case object NullP extends SqlParam

  // ========== 便捷构造方法 ==========
  def apply(value: Int): SqlParam = IntP(value)
  def apply(value: Long): SqlParam = LongP(value)
  def apply(value: Short): SqlParam = ShortP(value)
  def apply(value: Byte): SqlParam = ByteP(value)
  def apply(value: Float): SqlParam = FloatP(value)
  def apply(value: Double): SqlParam = DoubleP(value)
  def apply(value: Boolean): SqlParam = BooleanP(value)
  def apply(value: String): SqlParam = if value == null then NullP else StringP(value)
  def apply(value: java.math.BigDecimal): SqlParam = if value == null then NullP else BigDecimalP(value)
  def apply(value: LocalDate): SqlParam = if value == null then NullP else LocalDateP(value)
  def apply(value: LocalTime): SqlParam = if value == null then NullP else LocalTimeP(value)
  def apply(value: LocalDateTime): SqlParam = if value == null then NullP else LocalDateTimeP(value)
  def apply(value: java.sql.Timestamp): SqlParam = if value == null then NullP else TimestampP(value)
  def apply(value: OffsetDateTime): SqlParam = if value == null then NullP else OffsetDateTimeP(value)
  def apply(value: Array[Byte]): SqlParam = if value == null then NullP else BytesP(value)

  /** Option 处理 */
  def fromOption[T](opt: Option[T], f: T => SqlParam): SqlParam =
    opt.map(f).getOrElse(NullP)
}
