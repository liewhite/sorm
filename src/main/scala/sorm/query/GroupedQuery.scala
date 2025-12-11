package sorm.query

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
  * - count, sum, avg, min, max (aggregates)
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
) {

  /** Add HAVING clause */
  def having(condition: ValueExpr): GroupedQuery[T, K] =
    new GroupedQuery[T, K](tableName, groupFields, whereCondition, Some(condition), keyDecoder, dialect)

  /** Grouped COUNT(*) - returns GroupedAggregateQuery[(K, Long)] */
  def count: GroupedAggregateQuery[(K, Long)] =
    AggregateBuilder.count(this)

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
