package sorm.ast

import java.sql.{PreparedStatement, Types}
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

  // ========== 便捷构造方法（要求非空值）==========
  // 注意：这些方法要求参数非空。对于可空值，请使用 Option[T] + Encoder[Option[T]]
  def apply(value: Int): SqlParam = IntP(value)
  def apply(value: Long): SqlParam = LongP(value)
  def apply(value: Short): SqlParam = ShortP(value)
  def apply(value: Byte): SqlParam = ByteP(value)
  def apply(value: Float): SqlParam = FloatP(value)
  def apply(value: Double): SqlParam = DoubleP(value)
  def apply(value: Boolean): SqlParam = BooleanP(value)
  def apply(value: String): SqlParam = StringP(value)
  def apply(value: java.math.BigDecimal): SqlParam = BigDecimalP(value)
  def apply(value: LocalDate): SqlParam = LocalDateP(value)
  def apply(value: LocalTime): SqlParam = LocalTimeP(value)
  def apply(value: LocalDateTime): SqlParam = LocalDateTimeP(value)
  def apply(value: java.sql.Timestamp): SqlParam = TimestampP(value)
  def apply(value: OffsetDateTime): SqlParam = OffsetDateTimeP(value)
  def apply(value: Array[Byte]): SqlParam = BytesP(value)

  /** Option 处理 - 用于可空值 */
  def fromOption[T](opt: Option[T], f: T => SqlParam): SqlParam =
    opt.map(f).getOrElse(NullP)

  // ========== 统一的 PreparedStatement 设置逻辑 ==========

  /** 将 SqlParam 设置到 PreparedStatement 的指定位置
    *
    * 这是设置 SQL 参数的唯一入口点，确保所有类型的处理逻辑集中在一处。
    *
    * @param ps    PreparedStatement
    * @param index 从 1 开始的 JDBC 参数索引
    * @param param 要设置的参数
    */
  def setTo(ps: PreparedStatement, index: Int, param: SqlParam): Unit = param match {
    case IntP(v)            => ps.setInt(index, v)
    case LongP(v)           => ps.setLong(index, v)
    case ShortP(v)          => ps.setShort(index, v)
    case ByteP(v)           => ps.setByte(index, v)
    case FloatP(v)          => ps.setFloat(index, v)
    case DoubleP(v)         => ps.setDouble(index, v)
    case BooleanP(v)        => ps.setBoolean(index, v)
    case StringP(v)         => ps.setString(index, v)
    case BigDecimalP(v)     => ps.setBigDecimal(index, v)
    case LocalDateP(v)      => ps.setObject(index, v)
    case LocalTimeP(v)      => ps.setTime(index, java.sql.Time.valueOf(v.withNano(0)))  // 截断纳秒，MySQL TIME 不支持微秒
    case LocalDateTimeP(v)  => ps.setObject(index, v)
    case TimestampP(v)      => ps.setTimestamp(index, v)
    case OffsetDateTimeP(v) => ps.setObject(index, v)
    case BytesP(v)          => ps.setBytes(index, v)
    case NullP              => ps.setNull(index, Types.NULL)
  }

  /** 批量设置参数 */
  def setAll(ps: PreparedStatement, params: List[SqlParam]): Unit =
    params.zipWithIndex.foreach { case (param, idx) =>
      setTo(ps, idx + 1, param)
    }
}
