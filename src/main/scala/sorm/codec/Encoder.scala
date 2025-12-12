package sorm.codec

import java.sql.{PreparedStatement, Types}
import java.time.{LocalDate, LocalDateTime, LocalTime, Instant, OffsetDateTime, ZonedDateTime}
import java.util.UUID
import scala.quoted.*
import sorm.ast.SqlParam
import sorm.ast.SqlParam.*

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

  /** 获取编码后的值 (用于 SQL 参数收集，类型安全) */
  def toParam(value: T): SqlParam
}

object Encoder {

  def apply[T](using enc: Encoder[T]): Encoder[T] = enc

  // ========== 基础类型 ==========

  given Encoder[Int] with {
    def encode(ps: PreparedStatement, i: Int, v: Int): Unit = ps.setInt(i, v)
    def toParam(value: Int): SqlParam = IntP(value)
  }

  given Encoder[Long] with {
    def encode(ps: PreparedStatement, i: Int, v: Long): Unit = ps.setLong(i, v)
    def toParam(value: Long): SqlParam = LongP(value)
  }

  given Encoder[Short] with {
    def encode(ps: PreparedStatement, i: Int, v: Short): Unit = ps.setShort(i, v)
    def toParam(value: Short): SqlParam = ShortP(value)
  }

  given Encoder[Byte] with {
    def encode(ps: PreparedStatement, i: Int, v: Byte): Unit = ps.setByte(i, v)
    def toParam(value: Byte): SqlParam = ByteP(value)
  }

  given Encoder[Float] with {
    def encode(ps: PreparedStatement, i: Int, v: Float): Unit = ps.setFloat(i, v)
    def toParam(value: Float): SqlParam = FloatP(value)
  }

  given Encoder[Double] with {
    def encode(ps: PreparedStatement, i: Int, v: Double): Unit = ps.setDouble(i, v)
    def toParam(value: Double): SqlParam = DoubleP(value)
  }

  given Encoder[Boolean] with {
    def encode(ps: PreparedStatement, i: Int, v: Boolean): Unit = ps.setBoolean(i, v)
    def toParam(value: Boolean): SqlParam = BooleanP(value)
  }

  given Encoder[String] with {
    def encode(ps: PreparedStatement, i: Int, v: String): Unit =
      if v == null then ps.setNull(i, Types.VARCHAR)
      else ps.setString(i, v)
    def toParam(value: String): SqlParam = SqlParam(value)
  }

  // ========== 大数类型 ==========

  given Encoder[BigDecimal] with {
    def encode(ps: PreparedStatement, index: Int, value: BigDecimal): Unit =
      if value == null then ps.setNull(index, Types.DECIMAL)
      else ps.setBigDecimal(index, value.bigDecimal)

    def toParam(value: BigDecimal): SqlParam =
      if value == null then NullP else BigDecimalP(value.bigDecimal)
  }

  given Encoder[BigInt] with {
    def encode(ps: PreparedStatement, index: Int, value: BigInt): Unit =
      if value == null then ps.setNull(index, Types.BIGINT)
      else ps.setBigDecimal(index, new java.math.BigDecimal(value.bigInteger))

    def toParam(value: BigInt): SqlParam =
      if value == null then NullP else BigDecimalP(new java.math.BigDecimal(value.bigInteger))
  }

  // ========== Java 时间类型 ==========

  given Encoder[LocalDate] with {
    def encode(ps: PreparedStatement, i: Int, v: LocalDate): Unit =
      if v == null then ps.setNull(i, Types.DATE)
      else ps.setObject(i, v)
    def toParam(value: LocalDate): SqlParam = SqlParam(value)
  }

  given Encoder[LocalDateTime] with {
    def encode(ps: PreparedStatement, i: Int, v: LocalDateTime): Unit =
      if v == null then ps.setNull(i, Types.TIMESTAMP)
      else ps.setObject(i, v)
    def toParam(value: LocalDateTime): SqlParam = SqlParam(value)
  }

  given Encoder[LocalTime] with {
    def encode(ps: PreparedStatement, i: Int, v: LocalTime): Unit =
      if v == null then ps.setNull(i, Types.TIME)
      else ps.setTime(i, java.sql.Time.valueOf(v.withNano(0)))  // 截断纳秒，MySQL TIME 不支持
    def toParam(value: LocalTime): SqlParam = SqlParam(value)
  }

  given Encoder[Instant] with {
    def encode(ps: PreparedStatement, index: Int, value: Instant): Unit =
      if value == null then ps.setNull(index, Types.TIMESTAMP)
      else ps.setTimestamp(index, java.sql.Timestamp.from(value))

    def toParam(value: Instant): SqlParam =
      if value == null then NullP else TimestampP(java.sql.Timestamp.from(value))
  }

  given Encoder[OffsetDateTime] with {
    def encode(ps: PreparedStatement, i: Int, v: OffsetDateTime): Unit =
      if v == null then ps.setNull(i, Types.TIMESTAMP_WITH_TIMEZONE)
      else ps.setObject(i, v)
    def toParam(value: OffsetDateTime): SqlParam = SqlParam(value)
  }

  given Encoder[ZonedDateTime] with {
    def encode(ps: PreparedStatement, index: Int, value: ZonedDateTime): Unit =
      if value == null then ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE)
      else ps.setObject(index, value.toOffsetDateTime)

    def toParam(value: ZonedDateTime): SqlParam =
      if value == null then NullP else OffsetDateTimeP(value.toOffsetDateTime)
  }

  // ========== 其他类型 ==========

  given Encoder[UUID] with {
    def encode(ps: PreparedStatement, index: Int, value: UUID): Unit =
      if value == null then ps.setNull(index, Types.VARCHAR)
      else ps.setString(index, value.toString)

    def toParam(value: UUID): SqlParam =
      if value == null then NullP else StringP(value.toString)
  }

  given Encoder[Array[Byte]] with {
    def encode(ps: PreparedStatement, i: Int, v: Array[Byte]): Unit =
      if v == null then ps.setNull(i, Types.BINARY)
      else ps.setBytes(i, v)
    def toParam(value: Array[Byte]): SqlParam = SqlParam(value)
  }

  // ========== Option 处理 ==========

  given [T](using enc: Encoder[T]): Encoder[Option[T]] with {
    def encode(ps: PreparedStatement, index: Int, value: Option[T]): Unit =
      value match {
        case Some(v) => enc.encode(ps, index, v)
        case None    => ps.setNull(index, Types.NULL)
      }

    def toParam(value: Option[T]): SqlParam =
      value.map(enc.toParam).getOrElse(NullP)
  }
}

/** 字段编码器 - 用于从 case class 提取字段名和值 */
trait FieldEncoder[T] {
  /** 获取字段名和编码后的值列表 (类型安全) */
  def fields(value: T): List[(String, SqlParam)]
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
        def fields(value: T): List[(String, SqlParam)] = ${
          val fieldExtractors: List[Expr[(String, SqlParam)]] = caseFields.map { field =>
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
