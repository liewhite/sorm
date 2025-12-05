package zio.jooq.codec

import scala.quoted.*
import java.time.{LocalDate, LocalDateTime, LocalTime, Instant, OffsetDateTime, ZonedDateTime}
import java.util.UUID
import java.math.{BigDecimal => JBigDecimal}

/** Encode Scala value to jOOQ parameter */
trait Encoder[T] {
  def encode(value: T): Any
}

object Encoder {

  def apply[T](using enc: Encoder[T]): Encoder[T] = enc

  // Primitive types - pass through to jOOQ
  given Encoder[Int] = v => v
  given Encoder[Long] = v => v
  given Encoder[Short] = v => v
  given Encoder[Byte] = v => v
  given Encoder[Float] = v => v
  given Encoder[Double] = v => v
  given Encoder[Boolean] = v => v
  given Encoder[String] = v => v

  given Encoder[BigDecimal] = v => if v == null then null else v.bigDecimal
  given Encoder[BigInt] = v => if v == null then null else v.bigInteger

  // Java time types
  given Encoder[LocalDate] = v => v
  given Encoder[LocalDateTime] = v => v
  given Encoder[LocalTime] = v => v
  given Encoder[Instant] = v => v
  given Encoder[OffsetDateTime] = v => v
  given Encoder[ZonedDateTime] = v => v

  // UUID
  given Encoder[UUID] = v => v

  // Byte array
  given Encoder[Array[Byte]] = v => v

  // Option handling
  given [T](using enc: Encoder[T]): Encoder[Option[T]] = {
    case Some(v) => enc.encode(v)
    case None => null
  }

  // Iterable for IN clause
  given [T](using enc: Encoder[T]): Encoder[Iterable[T]] =
    values => values.map(enc.encode).toSeq

  /** Derive encoder for case class at compile time */
  inline given derived[T <: Product]: Encoder[T] = ${ EncoderMacro.deriveCaseClass[T] }
}

/** Field encoder for extracting values from case class */
trait FieldEncoder[T] {
  def fields(value: T): List[(String, Any)]
}

object FieldEncoder {

  /** Derive field encoder for case class at compile time */
  inline given derived[T <: Product]: FieldEncoder[T] = ${ EncoderMacro.deriveFieldEncoder[T] }
}

object EncoderMacro {

  def deriveCaseClass[T <: Product: Type](using Quotes): Expr[Encoder[T]] = {
    import quotes.reflect.*

    val tpe = TypeRepr.of[T]
    val sym = tpe.typeSymbol

    if !sym.flags.is(Flags.Case) then
      report.errorAndAbort(s"${sym.name} must be a case class")

    '{
      new Encoder[T] {
        def encode(value: T): Any = value
      }
    }
  }

  def deriveFieldEncoder[T <: Product: Type](using Quotes): Expr[FieldEncoder[T]] = {
    import quotes.reflect.*

    val tpe = TypeRepr.of[T]
    val sym = tpe.typeSymbol

    if !sym.flags.is(Flags.Case) then
      report.errorAndAbort(s"${sym.name} must be a case class")

    val caseFields = sym.caseFields

    '{
      new FieldEncoder[T] {
        def fields(value: T): List[(String, Any)] = {
          ${
            val tuples: List[Expr[(String, Any)]] = caseFields.map { fld =>
              val fieldName = fld.name
              val fieldType = fld.tree match {
                case vd: ValDef => vd.tpt.tpe
                case _ => report.errorAndAbort(s"Cannot get type of field ${fld.name}")
              }
              fieldType.asType match {
                case '[ft] =>
                  val encoder = Expr.summon[Encoder[ft]].getOrElse {
                    report.errorAndAbort(s"No Encoder found for ${fieldType.show}")
                  }
                  '{
                    val fieldValue = ${
                      Select('{ value }.asTerm, fld).asExprOf[ft]
                    }
                    (${ Expr(fieldName) }, $encoder.encode(fieldValue))
                  }
              }
            }
            Expr.ofList(tuples)
          }
        }
      }
    }
  }
}
