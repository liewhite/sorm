package sorm.codec

import java.sql.PreparedStatement
import java.time.{LocalDate, LocalDateTime, LocalTime, Instant, OffsetDateTime, ZonedDateTime}
import java.util.UUID
import scala.deriving.Mirror
import scala.compiletime.{constValueTuple, erasedValue, summonInline}
import sorm.ast.SqlParam
import sorm.ast.SqlParam.*

/** 将 Scala 值编码为 SQL 参数
  *
  * 设计原则：
  * - toParam 是唯一的转换逻辑，将 Scala 值转换为 SqlParam
  * - encode 委托给 toParam + SqlParam.setTo，避免重复逻辑
  * - null 处理统一在 toParam 中进行
  */
trait Encoder[T] {
  /** 将 Scala 值转换为类型安全的 SqlParam
    *
    * 这是核心转换方法，所有逻辑集中在此。
    */
  def toParam(value: T): SqlParam

  /** 将值设置到 PreparedStatement
    *
    * 默认实现委托给 toParam + SqlParam.setTo，子类无需重写。
    */
  def encode(ps: PreparedStatement, index: Int, value: T): Unit =
    SqlParam.setTo(ps, index, toParam(value))
}

object Encoder {

  def apply[T](using enc: Encoder[T]): Encoder[T] = enc

  // ========== 基础类型 ==========

  given Encoder[Int] with {
    def toParam(value: Int): SqlParam = IntP(value)
  }

  given Encoder[Long] with {
    def toParam(value: Long): SqlParam = LongP(value)
  }

  given Encoder[Short] with {
    def toParam(value: Short): SqlParam = ShortP(value)
  }

  given Encoder[Byte] with {
    def toParam(value: Byte): SqlParam = ByteP(value)
  }

  given Encoder[Float] with {
    def toParam(value: Float): SqlParam = FloatP(value)
  }

  given Encoder[Double] with {
    def toParam(value: Double): SqlParam = DoubleP(value)
  }

  given Encoder[Boolean] with {
    def toParam(value: Boolean): SqlParam = BooleanP(value)
  }

  given Encoder[String] with {
    def toParam(value: String): SqlParam =
      if value == null then NullP else StringP(value)
  }

  // ========== 大数类型 ==========

  given Encoder[BigDecimal] with {
    def toParam(value: BigDecimal): SqlParam =
      if value == null then NullP else BigDecimalP(value.bigDecimal)
  }

  given Encoder[BigInt] with {
    def toParam(value: BigInt): SqlParam =
      if value == null then NullP else BigDecimalP(new java.math.BigDecimal(value.bigInteger))
  }

  // ========== Java 时间类型 ==========

  given Encoder[LocalDate] with {
    def toParam(value: LocalDate): SqlParam =
      if value == null then NullP else LocalDateP(value)
  }

  given Encoder[LocalDateTime] with {
    def toParam(value: LocalDateTime): SqlParam =
      if value == null then NullP else LocalDateTimeP(value)
  }

  given Encoder[LocalTime] with {
    def toParam(value: LocalTime): SqlParam =
      if value == null then NullP else LocalTimeP(value)
  }

  given Encoder[Instant] with {
    def toParam(value: Instant): SqlParam =
      if value == null then NullP else TimestampP(java.sql.Timestamp.from(value))
  }

  given Encoder[OffsetDateTime] with {
    def toParam(value: OffsetDateTime): SqlParam =
      if value == null then NullP else OffsetDateTimeP(value)
  }

  given Encoder[ZonedDateTime] with {
    def toParam(value: ZonedDateTime): SqlParam =
      if value == null then NullP else OffsetDateTimeP(value.toOffsetDateTime)
  }

  // ========== 其他类型 ==========

  given Encoder[UUID] with {
    def toParam(value: UUID): SqlParam =
      if value == null then NullP else StringP(value.toString)
  }

  given Encoder[Array[Byte]] with {
    def toParam(value: Array[Byte]): SqlParam =
      if value == null then NullP else BytesP(value)
  }

  // ========== Option 处理 ==========

  given [T](using enc: Encoder[T]): Encoder[Option[T]] with {
    def toParam(value: Option[T]): SqlParam =
      value.map(enc.toParam).getOrElse(NullP)
  }
}

/** 字段编码器 - 用于从 case class 提取字段名和值
  *
  * 使用 Mirror 机制派生，无需宏
  */
trait FieldEncoder[T] {
  /** 获取字段名和编码后的值列表 (类型安全) */
  def fields(value: T): List[(String, SqlParam)]
}

object FieldEncoder {
  def apply[T](using enc: FieldEncoder[T]): FieldEncoder[T] = enc

  /** 编译期派生 case class 的 FieldEncoder (Mirror 实现) */
  inline given derived[T <: Product](using m: Mirror.ProductOf[T]): FieldEncoder[T] =
    new FieldEncoder[T] {
      private val labels: List[String] = getLabels[m.MirroredElemLabels]
      private val encoders: List[Encoder[?]] = summonEncoders[m.MirroredElemTypes]

      def fields(value: T): List[(String, SqlParam)] = {
        val tuple = Tuple.fromProductTyped(value)
        val values = tuple.productIterator.toList
        labels.zip(encoders.zip(values)).map { case (name, (enc, v)) =>
          (name, enc.asInstanceOf[Encoder[Any]].toParam(v))
        }
      }
    }

  /** 递归获取字段名 */
  private inline def getLabels[T <: Tuple]: List[String] =
    inline erasedValue[T] match {
      case _: EmptyTuple => Nil
      case _: (h *: t) => constValueTuple[h *: EmptyTuple].productElement(0).asInstanceOf[String] :: getLabels[t]
    }

  /** 递归 summon 所有元素类型的 Encoder */
  private inline def summonEncoders[T <: Tuple]: List[Encoder[?]] =
    inline erasedValue[T] match {
      case _: EmptyTuple => Nil
      case _: (h *: t) => summonInline[Encoder[h]] :: summonEncoders[t]
    }
}
