package sorm.query.dsl

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import sorm.`macro`.AggregateMacro
import zio.*
import java.sql.SQLException

/** GroupedQuery - query after .groupBy()
  *
  * After .groupBy(), you can:
  * - count, sum, avg, min, max (aggregates via Aggregatable)
  * - having (filter on aggregates)
  *
  * You cannot:
  * - filter (should be done before groupBy)
  * - map
  * - sortBy
  * - take/drop
  * - distinct
  * - update/delete
  */
final class GroupedQuery[T <: Product, K](
  private[sorm] val tableName: String,
  private[sorm] val groupFields: List[String],
  private[sorm] val whereCondition: Option[ValueExpr],
  private[sorm] val havingCondition: Option[ValueExpr],
  private[sorm] val keyDecoder: Decoder[K],
  val dialect: Dialect
) extends Aggregatable[T] {

  // ========== Aggregatable Implementation ==========

  type AggResult[R] = GroupedAggregateQuery[(K, R)]

  protected def aggTableName: String = tableName
  protected def aggWhereCondition: Option[ValueExpr] = whereCondition
  protected def aggGroupByFields: List[String] = groupFields

  protected def buildAggResult[R](stmt: SelectStmt, decoder: Decoder[R]): GroupedAggregateQuery[(K, R)] = {
    // 组合 keyDecoder 和 valueDecoder 为 tupleDecoder
    val tupleDecoder = new Decoder[(K, R)] {
      def decode(rs: java.sql.ResultSet, index: Int): (K, R) = {
        val key = keyDecoder.decode(rs, index)
        val value = decoder.decode(rs, index + keyDecoder.arity)
        (key, value)
      }
      override def arity: Int = keyDecoder.arity + decoder.arity
    }
    GroupedAggregateQuery(stmt, tupleDecoder, dialect)
  }

  // ========== GroupedQuery Specific Operations ==========

  /** Add HAVING clause */
  def having(condition: ValueExpr): GroupedQuery[T, K] =
    new GroupedQuery[T, K](tableName, groupFields, whereCondition, Some(condition), keyDecoder, dialect)

  // ========== Aggregate Methods (宏包装器，调用 Aggregatable 的运行时方法) ==========

  /** Type-safe sum aggregation on grouped query */
  inline def sum[R](inline f: T => R): GroupedAggregateQuery[(K, Option[BigDecimal])] =
    ${ AggregateMacro.sumGroupedImpl[T, K, R]('{ this }, 'f) }

  /** Type-safe avg aggregation on grouped query */
  inline def avg[R](inline f: T => R): GroupedAggregateQuery[(K, Option[BigDecimal])] =
    ${ AggregateMacro.avgGroupedImpl[T, K, R]('{ this }, 'f) }

  /** Type-safe min aggregation on grouped query */
  inline def min[R](inline f: T => R): GroupedAggregateQuery[(K, Option[R])] =
    ${ AggregateMacro.minGroupedImpl[T, K, R]('{ this }, 'f) }

  /** Type-safe max aggregation on grouped query */
  inline def max[R](inline f: T => R): GroupedAggregateQuery[(K, Option[R])] =
    ${ AggregateMacro.maxGroupedImpl[T, K, R]('{ this }, 'f) }

  // ========== Internal Accessors ==========

  private[sorm] def getTableName: String = tableName
  private[sorm] def getGroupFields: List[String] = groupFields
  private[sorm] def getWhereCondition: Option[ValueExpr] = whereCondition
  private[sorm] def getKeyDecoder: Decoder[K] = keyDecoder
}

object GroupedQuery {
  def apply[T <: Product, K](
    tableName: String,
    groupFields: List[String],
    whereCondition: Option[ValueExpr],
    keyDecoder: Decoder[K],
    dialect: Dialect
  ): GroupedQuery[T, K] =
    new GroupedQuery(tableName, groupFields, whereCondition, None, keyDecoder, dialect)
}
