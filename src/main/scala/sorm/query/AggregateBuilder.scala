package sorm.query

import sorm.ast.*
import sorm.codec.Decoder

/** 运行时聚合构建器
  *
  * 宏只负责提取字段名，实际的 AST 构建和结果包装在这里完成。
  * 通过 Aggregatable type class 实现统一处理。
  */
object AggregateBuilder {

  // ========== 基础 Decoder ==========

  /** BigDecimal Decoder - 用于生成 Option[BigDecimal] */
  private val bigDecimalDecoder: Decoder[BigDecimal] =
    new Decoder[BigDecimal] {
      def decode(rs: java.sql.ResultSet, index: Int): BigDecimal =
        BigDecimal(rs.getBigDecimal(index + 1))
    }

  /** Long Decoder - 用于 COUNT */
  private val longDecoder: Decoder[Long] =
    new Decoder[Long] {
      def decode(rs: java.sql.ResultSet, index: Int): Long = rs.getLong(index + 1)
    }

  /** Option[BigDecimal] Decoder - 通过通用工厂生成 */
  private val optionBigDecimalDecoder: Decoder[Option[BigDecimal]] =
    createOptionDecoder(bigDecimalDecoder)

  // ========== Unified Aggregate Methods ==========

  /** COUNT 聚合 - 统一实现 */
  def count[Q](q: Q)(using agg: Aggregatable[Q]): agg.AggResult[Long] = {
    val groupInfo = agg.groupByInfo(q)
    val groupByColumns = groupInfo.map(_.fields.map(c => ExprColumn(ColumnRef(c)))).getOrElse(Nil)

    val stmt = SelectStmt(
      columns = groupByColumns :+ ExprColumn(Count(), Some("cnt")),
      from = TableRef(agg.tableName(q)),
      where = agg.whereCondition(q),
      groupBy = groupInfo.map(_.fields.map(ColumnRef(_))).getOrElse(Nil)
    )
    agg.buildResult(q, stmt, longDecoder)
  }

  /** SUM 聚合 - 统一实现 */
  def sum[Q](q: Q, fieldName: String)(using agg: Aggregatable[Q]): agg.AggResult[Option[BigDecimal]] = {
    val groupInfo = agg.groupByInfo(q)
    val groupByColumns = groupInfo.map(_.fields.map(c => ExprColumn(ColumnRef(c)))).getOrElse(Nil)

    val stmt = SelectStmt(
      columns = groupByColumns :+ ExprColumn(Sum(ColumnRef(fieldName)), Some("agg")),
      from = TableRef(agg.tableName(q)),
      where = agg.whereCondition(q),
      groupBy = groupInfo.map(_.fields.map(ColumnRef(_))).getOrElse(Nil)
    )
    agg.buildResult(q, stmt, optionBigDecimalDecoder)
  }

  /** AVG 聚合 - 统一实现 */
  def avg[Q](q: Q, fieldName: String)(using agg: Aggregatable[Q]): agg.AggResult[Option[BigDecimal]] = {
    val groupInfo = agg.groupByInfo(q)
    val groupByColumns = groupInfo.map(_.fields.map(c => ExprColumn(ColumnRef(c)))).getOrElse(Nil)

    val stmt = SelectStmt(
      columns = groupByColumns :+ ExprColumn(Avg(ColumnRef(fieldName)), Some("agg")),
      from = TableRef(agg.tableName(q)),
      where = agg.whereCondition(q),
      groupBy = groupInfo.map(_.fields.map(ColumnRef(_))).getOrElse(Nil)
    )
    agg.buildResult(q, stmt, optionBigDecimalDecoder)
  }

  /** MIN 聚合 - 统一实现 */
  def min[Q, R](q: Q, fieldName: String, valueDecoder: Decoder[R])(using agg: Aggregatable[Q]): agg.AggResult[Option[R]] = {
    val groupInfo = agg.groupByInfo(q)
    val groupByColumns = groupInfo.map(_.fields.map(c => ExprColumn(ColumnRef(c)))).getOrElse(Nil)

    val optionDecoder = createOptionDecoder(valueDecoder)

    val stmt = SelectStmt(
      columns = groupByColumns :+ ExprColumn(Min(ColumnRef(fieldName)), Some("agg")),
      from = TableRef(agg.tableName(q)),
      where = agg.whereCondition(q),
      groupBy = groupInfo.map(_.fields.map(ColumnRef(_))).getOrElse(Nil)
    )
    agg.buildResult(q, stmt, optionDecoder)
  }

  /** MAX 聚合 - 统一实现 */
  def max[Q, R](q: Q, fieldName: String, valueDecoder: Decoder[R])(using agg: Aggregatable[Q]): agg.AggResult[Option[R]] = {
    val groupInfo = agg.groupByInfo(q)
    val groupByColumns = groupInfo.map(_.fields.map(c => ExprColumn(ColumnRef(c)))).getOrElse(Nil)

    val optionDecoder = createOptionDecoder(valueDecoder)

    val stmt = SelectStmt(
      columns = groupByColumns :+ ExprColumn(Max(ColumnRef(fieldName)), Some("agg")),
      from = TableRef(agg.tableName(q)),
      where = agg.whereCondition(q),
      groupBy = groupInfo.map(_.fields.map(ColumnRef(_))).getOrElse(Nil)
    )
    agg.buildResult(q, stmt, optionDecoder)
  }

  // ========== Helper ==========

  private def createOptionDecoder[R](valueDecoder: Decoder[R]): Decoder[Option[R]] =
    new Decoder[Option[R]] {
      def decode(rs: java.sql.ResultSet, index: Int): Option[R] = {
        val v = rs.getObject(index + 1)
        if (v == null) None else Some(valueDecoder.decode(rs, index))
      }
      override def arity: Int = 1
    }
}
