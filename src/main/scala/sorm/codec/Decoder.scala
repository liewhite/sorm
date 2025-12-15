package sorm.codec

import java.sql.ResultSet
import java.time.{LocalDate, LocalDateTime, LocalTime, Instant, OffsetDateTime, ZonedDateTime}
import java.util.UUID
import java.math.{BigDecimal => JBigDecimal}
import scala.NamedTuple.NamedTuple
import scala.deriving.Mirror
import scala.compiletime.{erasedValue, summonInline}

/** 从 JDBC ResultSet 解码到 Scala 类型
  *
  * 注意：JDBC 的列索引从 1 开始，但我们的 API 使用从 0 开始的索引，
  * 在实现中会自动转换 (index + 1)
  */
trait Decoder[T] {
  /** 从 ResultSet 的指定位置解码值
    *
    * @param rs    JDBC ResultSet
    * @param index 从 0 开始的列索引
    * @return 解码后的值
    */
  def decode(rs: ResultSet, index: Int): T

  /** 此解码器消费的列数 (用于 tuple/case class 组合) */
  def arity: Int = 1
}

object Decoder {

  def apply[T](using dec: Decoder[T]): Decoder[T] = dec

  // ========== 基础类型 ==========

  /** Null 处理策略说明：
    * - 基础类型（Int, Long, Boolean 等）：返回默认值（0, false）
    * - 引用类型（String, BigDecimal 等）：返回 null
    * - 对于可能为 null 的列，应使用 Option[T] 类型
    *
    * 注意：这种不一致性是为了兼容 JDBC 的行为，未来可能统一为：
    * - 非空列用 T（如果为 null 则抛出异常）
    * - 可空列用 Option[T]
    */

  given Decoder[Int] = (rs, i) => {
    val v = rs.getInt(i + 1)
    if rs.wasNull() then 0 else v
  }

  given Decoder[Long] = (rs, i) => {
    val v = rs.getLong(i + 1)
    if rs.wasNull() then 0L else v
  }

  given Decoder[Short] = (rs, i) => {
    val v = rs.getShort(i + 1)
    if rs.wasNull() then 0.toShort else v
  }

  given Decoder[Byte] = (rs, i) => {
    val v = rs.getByte(i + 1)
    if rs.wasNull() then 0.toByte else v
  }

  given Decoder[Float] = (rs, i) => {
    val v = rs.getFloat(i + 1)
    if rs.wasNull() then 0f else v
  }

  given Decoder[Double] = (rs, i) => {
    val v = rs.getDouble(i + 1)
    if rs.wasNull() then 0d else v
  }

  given Decoder[Boolean] = (rs, i) => {
    val v = rs.getBoolean(i + 1)
    if rs.wasNull() then false else v
  }

  given Decoder[String] = (rs, i) => rs.getString(i + 1)

  // ========== 大数类型 ==========

  given Decoder[BigDecimal] = (rs, i) => {
    val v = rs.getBigDecimal(i + 1)
    if v == null then null.asInstanceOf[BigDecimal] else BigDecimal(v)
  }

  given Decoder[BigInt] = (rs, i) => {
    val v = rs.getBigDecimal(i + 1)
    if v == null then null.asInstanceOf[BigInt] else BigInt(v.toBigInteger)
  }

  // ========== Java 时间类型 ==========

  given Decoder[LocalDate] = (rs, i) => rs.getObject(i + 1, classOf[LocalDate])

  given Decoder[LocalDateTime] = (rs, i) => rs.getObject(i + 1, classOf[LocalDateTime])

  given Decoder[LocalTime] = (rs, i) => rs.getObject(i + 1, classOf[LocalTime])

  given Decoder[Instant] = (rs, i) => {
    val ts = rs.getTimestamp(i + 1)
    if ts == null then null else ts.toInstant
  }

  given Decoder[OffsetDateTime] = (rs, i) => rs.getObject(i + 1, classOf[OffsetDateTime])

  given Decoder[ZonedDateTime] = (rs, i) => {
    val odt = rs.getObject(i + 1, classOf[OffsetDateTime])
    if odt == null then null else odt.toZonedDateTime
  }

  // ========== 其他类型 ==========

  given Decoder[UUID] = (rs, i) => {
    val s = rs.getString(i + 1)
    if s == null then null else UUID.fromString(s)
  }

  given Decoder[Array[Byte]] = (rs, i) => rs.getBytes(i + 1)

  // ========== Option 处理 ==========

  given [T](using dec: Decoder[T]): Decoder[Option[T]] with {
    def decode(rs: ResultSet, index: Int): Option[T] = {
      // 先尝试读取值
      val v = dec.decode(rs, index)
      // 检查是否为 null
      if rs.wasNull() then None else Some(v)
    }
    override def arity: Int = dec.arity
  }

  // ========== Tuple 解码器 ==========

  given [A, B](using da: Decoder[A], db: Decoder[B]): Decoder[(A, B)] with {
    def decode(rs: ResultSet, index: Int): (A, B) = {
      (da.decode(rs, index), db.decode(rs, index + da.arity))
    }
    override def arity: Int = da.arity + db.arity
  }

  given [A, B, C](using da: Decoder[A], db: Decoder[B], dc: Decoder[C]): Decoder[(A, B, C)] with {
    def decode(rs: ResultSet, index: Int): (A, B, C) = {
      val a = da.decode(rs, index)
      val b = db.decode(rs, index + da.arity)
      val c = dc.decode(rs, index + da.arity + db.arity)
      (a, b, c)
    }
    override def arity: Int = da.arity + db.arity + dc.arity
  }

  given [A, B, C, D](using da: Decoder[A], db: Decoder[B], dc: Decoder[C], dd: Decoder[D]): Decoder[(A, B, C, D)] with {
    def decode(rs: ResultSet, index: Int): (A, B, C, D) = {
      var idx = index
      val a = da.decode(rs, idx); idx += da.arity
      val b = db.decode(rs, idx); idx += db.arity
      val c = dc.decode(rs, idx); idx += dc.arity
      val d = dd.decode(rs, idx)
      (a, b, c, d)
    }
    override def arity: Int = da.arity + db.arity + dc.arity + dd.arity
  }

  given [A, B, C, D, E](using
    da: Decoder[A], db: Decoder[B], dc: Decoder[C], dd: Decoder[D], de: Decoder[E]
  ): Decoder[(A, B, C, D, E)] with {
    def decode(rs: ResultSet, index: Int): (A, B, C, D, E) = {
      var idx = index
      val a = da.decode(rs, idx); idx += da.arity
      val b = db.decode(rs, idx); idx += db.arity
      val c = dc.decode(rs, idx); idx += dc.arity
      val d = dd.decode(rs, idx); idx += dd.arity
      val e = de.decode(rs, idx)
      (a, b, c, d, e)
    }
    override def arity: Int = da.arity + db.arity + dc.arity + dd.arity + de.arity
  }

  // ========== NamedTuple 解码器 ==========
  // NamedTuple[N, V] 底层就是 V (普通 Tuple)，直接复用 Tuple Decoder

  given [N <: Tuple, V <: Tuple](using dv: Decoder[V]): Decoder[NamedTuple[N, V]] with {
    def decode(rs: ResultSet, index: Int): NamedTuple[N, V] = {
      dv.decode(rs, index).asInstanceOf[NamedTuple[N, V]]
    }
    override def arity: Int = dv.arity
  }

  // ========== Case Class 派生 (Mirror) ==========

  /** 编译期派生 case class 的 Decoder
    *
    * 使用 Scala 3 Mirror 机制，无需宏
    */
  inline given derived[T <: Product](using m: Mirror.ProductOf[T]): Decoder[T] =
    new Decoder[T] {
      private val elemDecoders: List[Decoder[?]] = summonDecoders[m.MirroredElemTypes]
      private val totalArity: Int = elemDecoders.map(_.arity).sum

      def decode(rs: ResultSet, startIndex: Int): T = {
        var idx = startIndex
        val values = elemDecoders.map { dec =>
          val v = dec.asInstanceOf[Decoder[Any]].decode(rs, idx)
          idx += dec.arity
          v
        }
        m.fromProduct(Tuple.fromArray(values.toArray))
      }

      override def arity: Int = totalArity
    }

  /** 递归 summon 所有元素类型的 Decoder */
  private inline def summonDecoders[T <: Tuple]: List[Decoder[?]] =
    inline erasedValue[T] match {
      case _: EmptyTuple => Nil
      case _: (h *: t) => summonInline[Decoder[h]] :: summonDecoders[t]
    }
}
