package zio.jooq.codec

import org.jooq.Record
import scala.quoted.*
import java.time.{LocalDate, LocalDateTime, LocalTime, Instant, OffsetDateTime, ZonedDateTime}
import java.util.UUID
import java.math.{BigDecimal => JBigDecimal}

/** Decode jOOQ Record to Scala type */
trait Decoder[T] {
  def decode(record: Record, index: Int): T
  def arity: Int = 1
}

object Decoder {

  def apply[T](using dec: Decoder[T]): Decoder[T] = dec

  // Primitive types
  given Decoder[Int] = (r, i) => {
    val v = r.get(i, classOf[java.lang.Integer])
    if v == null then 0 else v.intValue
  }

  given Decoder[Long] = (r, i) => {
    val v = r.get(i, classOf[java.lang.Long])
    if v == null then 0L else v.longValue
  }

  given Decoder[Short] = (r, i) => {
    val v = r.get(i, classOf[java.lang.Short])
    if v == null then 0.toShort else v.shortValue
  }

  given Decoder[Byte] = (r, i) => {
    val v = r.get(i, classOf[java.lang.Byte])
    if v == null then 0.toByte else v.byteValue
  }

  given Decoder[Float] = (r, i) => {
    val v = r.get(i, classOf[java.lang.Float])
    if v == null then 0f else v.floatValue
  }

  given Decoder[Double] = (r, i) => {
    val v = r.get(i, classOf[java.lang.Double])
    if v == null then 0d else v.doubleValue
  }

  given Decoder[Boolean] = (r, i) => {
    val v = r.get(i, classOf[java.lang.Boolean])
    if v == null then false else v.booleanValue
  }

  given Decoder[String] = (r, i) => r.get(i, classOf[String])

  given Decoder[BigDecimal] = (r, i) => {
    val v = r.get(i, classOf[JBigDecimal])
    if v == null then null.asInstanceOf[BigDecimal] else BigDecimal(v)
  }

  given Decoder[BigInt] = (r, i) => {
    val v = r.get(i, classOf[java.math.BigInteger])
    if v == null then null.asInstanceOf[BigInt] else BigInt(v)
  }

  // Java time types
  given Decoder[LocalDate] = (r, i) => r.get(i, classOf[LocalDate])

  given Decoder[LocalDateTime] = (r, i) => r.get(i, classOf[LocalDateTime])

  given Decoder[LocalTime] = (r, i) => r.get(i, classOf[LocalTime])

  given Decoder[Instant] = (r, i) => r.get(i, classOf[Instant])

  given Decoder[OffsetDateTime] = (r, i) => r.get(i, classOf[OffsetDateTime])

  given Decoder[ZonedDateTime] = (r, i) => r.get(i, classOf[ZonedDateTime])

  // UUID
  given Decoder[UUID] = (r, i) => r.get(i, classOf[UUID])

  // Byte array
  given Decoder[Array[Byte]] = (r, i) => r.get(i, classOf[Array[Byte]])

  // Option handling
  given [T](using dec: Decoder[T]): Decoder[Option[T]] with {
    def decode(record: Record, index: Int): Option[T] = {
      val v = record.getValue(index)
      if v == null then None else Some(dec.decode(record, index))
    }
    override def arity: Int = dec.arity
  }

  // Tuple decoders
  given [A, B](using da: Decoder[A], db: Decoder[B]): Decoder[(A, B)] with {
    def decode(record: Record, index: Int): (A, B) = {
      (da.decode(record, index), db.decode(record, index + da.arity))
    }
    override def arity: Int = da.arity + db.arity
  }

  given [A, B, C](using da: Decoder[A], db: Decoder[B], dc: Decoder[C]): Decoder[(A, B, C)] with {
    def decode(record: Record, index: Int): (A, B, C) = {
      val a = da.decode(record, index)
      val b = db.decode(record, index + da.arity)
      val c = dc.decode(record, index + da.arity + db.arity)
      (a, b, c)
    }
    override def arity: Int = da.arity + db.arity + dc.arity
  }

  given [A, B, C, D](using da: Decoder[A], db: Decoder[B], dc: Decoder[C], dd: Decoder[D]): Decoder[(A, B, C, D)] with {
    def decode(record: Record, index: Int): (A, B, C, D) = {
      var idx = index
      val a = da.decode(record, idx); idx += da.arity
      val b = db.decode(record, idx); idx += db.arity
      val c = dc.decode(record, idx); idx += dc.arity
      val d = dd.decode(record, idx)
      (a, b, c, d)
    }
    override def arity: Int = da.arity + db.arity + dc.arity + dd.arity
  }

  given [A, B, C, D, E](using
    da: Decoder[A], db: Decoder[B], dc: Decoder[C], dd: Decoder[D], de: Decoder[E]
  ): Decoder[(A, B, C, D, E)] with {
    def decode(record: Record, index: Int): (A, B, C, D, E) = {
      var idx = index
      val a = da.decode(record, idx); idx += da.arity
      val b = db.decode(record, idx); idx += db.arity
      val c = dc.decode(record, idx); idx += dc.arity
      val d = dd.decode(record, idx); idx += dd.arity
      val e = de.decode(record, idx)
      (a, b, c, d, e)
    }
    override def arity: Int = da.arity + db.arity + dc.arity + dd.arity + de.arity
  }

  /** Derive decoder for case class at compile time */
  inline given derived[T <: Product]: Decoder[T] = ${ DecoderMacro.deriveCaseClass[T] }
}

object DecoderMacro {

  def deriveCaseClass[T <: Product: Type](using Quotes): Expr[Decoder[T]] = {
    import quotes.reflect.*

    val tpe = TypeRepr.of[T]
    val sym = tpe.typeSymbol

    if !sym.flags.is(Flags.Case) then
      report.errorAndAbort(s"${sym.name} must be a case class")

    val fields = sym.caseFields

    // Generate decoder invocations for each field
    val fieldDecoders: List[(Symbol, Expr[Decoder[?]])] = fields.map { field =>
      val fieldType = field.tree match {
        case vd: ValDef => vd.tpt.tpe
        case _ => report.errorAndAbort(s"Cannot get type of field ${field.name}")
      }

      fieldType.asType match {
        case '[ft] =>
          val decoder = Expr.summon[Decoder[ft]].getOrElse {
            report.errorAndAbort(s"No Decoder found for type ${fieldType.show} in field ${field.name}")
          }
          (field, decoder)
      }
    }

    // Calculate total arity
    val arityExprs: List[Expr[Int]] = fieldDecoders.map { case (_, dec) =>
      '{ $dec.arity }
    }

    // Generate the decode method body
    '{
      new Decoder[T] {
        def decode(record: Record, startIndex: Int): T = {
          var idx = startIndex
          ${
            val args = fieldDecoders.map { case (field, decoder) =>
              val fieldType = field.tree match {
                case vd: ValDef => vd.tpt.tpe
                case _ => report.errorAndAbort(s"Cannot get type of field ${field.name}")
              }
              fieldType.asType match {
                case '[ft] =>
                  val typedDecoder = decoder.asExprOf[Decoder[ft]]
                  '{
                    val v = $typedDecoder.decode(record, idx)
                    idx += $typedDecoder.arity
                    v
                  }
              }
            }

            val companion = sym.companionModule
            val applyMethod = companion.methodMember("apply").head

            // Build the case class instance
            val argExprs = args.map(_.asTerm)
            val instance = Apply(
              Select(Ref(companion), applyMethod),
              argExprs.toList
            ).asExprOf[T]

            instance
          }
        }

        override def arity: Int = ${
          arityExprs.foldLeft('{ 0 }) { (acc, expr) =>
            '{ $acc + $expr }
          }
        }
      }
    }
  }
}
