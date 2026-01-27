package sorm.query.dsl

import sorm.ast.*
import sorm.codec.Decoder
import sorm.dialect.Dialect

/** Aggregatable trait: 提供聚合能力的统一接口
  *
  * 通过类型成员 AggResult 处理不同返回类型:
  * - TableQuery[T, D]   -> AggregateQuery[R]
  * - FilteredQuery[T]   -> AggregateQuery[R]
  * - GroupedQuery[T, K] -> GroupedAggregateQuery[(K, R)]
  *
  * 子类需要：
  * 1. 实现抽象成员
  * 2. 定义 inline def sum/avg/min/max 调用宏（宏生成对 protected 方法的调用）
  */
trait Aggregatable[T <: Product] {

  /** 聚合结果容器类型 */
  type AggResult[_]

  // ========== 抽象成员（子类实现）==========

  /** 获取表名 */
  protected def aggTableName: String

  /** 获取 WHERE 条件 */
  protected def aggWhereCondition: Option[ValueExpr]

  /** 获取 GROUP BY 字段列表，空表示非分组聚合 */
  protected def aggGroupByFields: List[String]

  /** 获取 dialect */
  def dialect: Dialect

  /** 构建聚合结果 */
  protected def buildAggResult[R](stmt: SelectStmt, decoder: Decoder[R]): AggResult[R]

  // ========== 不需要宏的聚合方法 ==========

  /** Count records */
  def count: AggResult[Long] = {
    val groupByColumns = aggGroupByFields.map(c => ExprColumn(ColumnRef(c)))
    val stmt = SelectStmt(
      columns = groupByColumns :+ ExprColumn(Count(), Some("cnt")),
      from = TableRef(aggTableName),
      where = aggWhereCondition,
      groupBy = aggGroupByFields.map(ColumnRef(_))
    )
    buildAggResult(stmt, Aggregatable.longDecoder)
  }

  // ========== 运行时实现方法（供宏生成的代码调用）==========

  protected[sorm] def sumByField(fieldName: String): AggResult[Option[BigDecimal]] = {
    val groupByColumns = aggGroupByFields.map(c => ExprColumn(ColumnRef(c)))
    val stmt = SelectStmt(
      columns = groupByColumns :+ ExprColumn(Sum(ColumnRef(fieldName)), Some("agg")),
      from = TableRef(aggTableName),
      where = aggWhereCondition,
      groupBy = aggGroupByFields.map(ColumnRef(_))
    )
    buildAggResult(stmt, Aggregatable.optionBigDecimalDecoder)
  }

  protected[sorm] def avgByField(fieldName: String): AggResult[Option[BigDecimal]] = {
    val groupByColumns = aggGroupByFields.map(c => ExprColumn(ColumnRef(c)))
    val stmt = SelectStmt(
      columns = groupByColumns :+ ExprColumn(Avg(ColumnRef(fieldName)), Some("agg")),
      from = TableRef(aggTableName),
      where = aggWhereCondition,
      groupBy = aggGroupByFields.map(ColumnRef(_))
    )
    buildAggResult(stmt, Aggregatable.optionBigDecimalDecoder)
  }

  protected[sorm] def minByField[R](fieldName: String, valueDecoder: Decoder[R]): AggResult[Option[R]] = {
    val groupByColumns = aggGroupByFields.map(c => ExprColumn(ColumnRef(c)))
    val optionDecoder = Aggregatable.createOptionDecoder(valueDecoder)
    val stmt = SelectStmt(
      columns = groupByColumns :+ ExprColumn(Min(ColumnRef(fieldName)), Some("agg")),
      from = TableRef(aggTableName),
      where = aggWhereCondition,
      groupBy = aggGroupByFields.map(ColumnRef(_))
    )
    buildAggResult(stmt, optionDecoder)
  }

  protected[sorm] def maxByField[R](fieldName: String, valueDecoder: Decoder[R]): AggResult[Option[R]] = {
    val groupByColumns = aggGroupByFields.map(c => ExprColumn(ColumnRef(c)))
    val optionDecoder = Aggregatable.createOptionDecoder(valueDecoder)
    val stmt = SelectStmt(
      columns = groupByColumns :+ ExprColumn(Max(ColumnRef(fieldName)), Some("agg")),
      from = TableRef(aggTableName),
      where = aggWhereCondition,
      groupBy = aggGroupByFields.map(ColumnRef(_))
    )
    buildAggResult(stmt, optionDecoder)
  }
}

object Aggregatable {

  // ========== 共享 Decoder ==========

  private[query] val longDecoder: Decoder[Long] =
    new Decoder[Long] {
      def decode(rs: java.sql.ResultSet, index: Int): Long = rs.getLong(index + 1)
    }

  private val bigDecimalDecoder: Decoder[BigDecimal] =
    new Decoder[BigDecimal] {
      def decode(rs: java.sql.ResultSet, index: Int): BigDecimal =
        BigDecimal(rs.getBigDecimal(index + 1))
    }

  private[query] val optionBigDecimalDecoder: Decoder[Option[BigDecimal]] =
    createOptionDecoder(bigDecimalDecoder)

  private[query] def createOptionDecoder[R](valueDecoder: Decoder[R]): Decoder[Option[R]] =
    new Decoder[Option[R]] {
      def decode(rs: java.sql.ResultSet, index: Int): Option[R] = {
        val v = rs.getObject(index + 1)
        if (v == null) None else Some(valueDecoder.decode(rs, index))
      }
      override def arity: Int = 1
    }
}
