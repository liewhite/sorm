package sorm.codec

import java.sql.{PreparedStatement, Types}
import java.time.{LocalDate, LocalDateTime, LocalTime, Instant, OffsetDateTime, ZonedDateTime}
import java.util.UUID
import scala.quoted.*

/** 将 Scala 值编码到 JDBC PreparedStatement
  *
  * 注意：JDBC 的参数索引从 1 开始
  */
trait Encoder[T] {
  /** 将值设置到 PreparedStatement 的指定位置
    *
    * @param ps    PreparedStatement
    * @param index 从 1 开始的参数索引
    * @param value 要编码的值
    */
  def encode(ps: PreparedStatement, index: Int, value: T): Unit

  /** 获取编码后的值 (用于 SQL 参数收集) */
  def toParam(value: T): Any = value
}

object Encoder {

  def apply[T](using enc: Encoder[T]): Encoder[T] = enc

  // ========== 基础类型 ==========

  given Encoder[Int] = (ps, i, v) => ps.setInt(i, v)

  given Encoder[Long] = (ps, i, v) => ps.setLong(i, v)

  given Encoder[Short] = (ps, i, v) => ps.setShort(i, v)

  given Encoder[Byte] = (ps, i, v) => ps.setByte(i, v)

  given Encoder[Float] = (ps, i, v) => ps.setFloat(i, v)

  given Encoder[Double] = (ps, i, v) => ps.setDouble(i, v)

  given Encoder[Boolean] = (ps, i, v) => ps.setBoolean(i, v)

  given Encoder[String] = (ps, i, v) =>
    if v == null then ps.setNull(i, Types.VARCHAR)
    else ps.setString(i, v)

  // ========== 大数类型 ==========

  given Encoder[BigDecimal] with {
    def encode(ps: PreparedStatement, index: Int, value: BigDecimal): Unit =
      if value == null then ps.setNull(index, Types.DECIMAL)
      else ps.setBigDecimal(index, value.bigDecimal)

    override def toParam(value: BigDecimal): Any =
      if value == null then null else value.bigDecimal
  }

  given Encoder[BigInt] with {
    def encode(ps: PreparedStatement, index: Int, value: BigInt): Unit =
      if value == null then ps.setNull(index, Types.BIGINT)
      else ps.setBigDecimal(index, new java.math.BigDecimal(value.bigInteger))

    override def toParam(value: BigInt): Any =
      if value == null then null else new java.math.BigDecimal(value.bigInteger)
  }

  // ========== Java 时间类型 ==========

  given Encoder[LocalDate] = (ps, i, v) =>
    if v == null then ps.setNull(i, Types.DATE)
    else ps.setObject(i, v)

  given Encoder[LocalDateTime] = (ps, i, v) =>
    if v == null then ps.setNull(i, Types.TIMESTAMP)
    else ps.setObject(i, v)

  given Encoder[LocalTime] = (ps, i, v) =>
    if v == null then ps.setNull(i, Types.TIME)
    else ps.setTime(i, java.sql.Time.valueOf(v.withNano(0)))  // 截断纳秒，MySQL TIME 不支持

  given Encoder[Instant] with {
    def encode(ps: PreparedStatement, index: Int, value: Instant): Unit =
      if value == null then ps.setNull(index, Types.TIMESTAMP)
      else ps.setTimestamp(index, java.sql.Timestamp.from(value))

    override def toParam(value: Instant): Any =
      if value == null then null else java.sql.Timestamp.from(value)
  }

  given Encoder[OffsetDateTime] = (ps, i, v) =>
    if v == null then ps.setNull(i, Types.TIMESTAMP_WITH_TIMEZONE)
    else ps.setObject(i, v)

  given Encoder[ZonedDateTime] with {
    def encode(ps: PreparedStatement, index: Int, value: ZonedDateTime): Unit =
      if value == null then ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE)
      else ps.setObject(index, value.toOffsetDateTime)

    override def toParam(value: ZonedDateTime): Any =
      if value == null then null else value.toOffsetDateTime
  }

  // ========== 其他类型 ==========

  given Encoder[UUID] with {
    def encode(ps: PreparedStatement, index: Int, value: UUID): Unit =
      if value == null then ps.setNull(index, Types.VARCHAR)
      else ps.setString(index, value.toString)

    override def toParam(value: UUID): Any =
      if value == null then null else value.toString
  }

  given Encoder[Array[Byte]] = (ps, i, v) =>
    if v == null then ps.setNull(i, Types.BINARY)
    else ps.setBytes(i, v)

  // ========== Option 处理 ==========

  given [T](using enc: Encoder[T]): Encoder[Option[T]] with {
    def encode(ps: PreparedStatement, index: Int, value: Option[T]): Unit =
      value match {
        case Some(v) => enc.encode(ps, index, v)
        case None    => ps.setNull(index, Types.NULL)
      }

    override def toParam(value: Option[T]): Any =
      value.map(enc.toParam).orNull
  }

  // ========== Iterable (用于 IN 子句) ==========

  given [T](using enc: Encoder[T]): Encoder[Iterable[T]] with {
    def encode(ps: PreparedStatement, index: Int, value: Iterable[T]): Unit = {
      // 这个方法不应该直接调用，IN 子句需要特殊处理
      throw new UnsupportedOperationException(
        "Iterable encoder should not be used directly. Use toParam for IN clause."
      )
    }

    override def toParam(value: Iterable[T]): Any =
      value.map(enc.toParam).toList
  }
}

/** 字段编码器 - 用于从 case class 提取字段名和值 */
trait FieldEncoder[T] {
  /** 获取字段名和编码后的值列表 */
  def fields(value: T): List[(String, Any)]
}

object FieldEncoder {
  def apply[T](using enc: FieldEncoder[T]): FieldEncoder[T] = enc

  /** 编译期派生 case class 的 FieldEncoder */
  inline given derived[T <: Product]: FieldEncoder[T] = ${ FieldEncoderMacro.derive[T] }
}

/** FieldEncoder 宏实现 */
object FieldEncoderMacro {

  def derive[T <: Product: Type](using Quotes): Expr[FieldEncoder[T]] = {
    import quotes.reflect.*

    val tpe = TypeRepr.of[T]
    val sym = tpe.typeSymbol

    if !sym.flags.is(Flags.Case) then
      report.errorAndAbort(s"${sym.name} must be a case class")

    val caseFields = sym.caseFields

    '{
      new FieldEncoder[T] {
        def fields(value: T): List[(String, Any)] = ${
          val fieldExtractors: List[Expr[(String, Any)]] = caseFields.map { field =>
            val fieldName = Expr(field.name)
            val fieldType = field.tree match {
              case vd: ValDef => vd.tpt.tpe
              case _ => report.errorAndAbort(s"Cannot get type of field ${field.name}")
            }
            fieldType.asType match {
              case '[ft] =>
                val encoder = Expr.summon[Encoder[ft]].getOrElse {
                  report.errorAndAbort(s"No Encoder found for type ${fieldType.show} in field ${field.name}")
                }
                val fieldValue = Select('{ value }.asTerm, field).asExprOf[ft]
                '{ ($fieldName, $encoder.toParam($fieldValue)) }
            }
          }
          Expr.ofList(fieldExtractors)
        }
      }
    }
  }
}
