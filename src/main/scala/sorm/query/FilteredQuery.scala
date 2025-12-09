package sorm.query

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import zio.*
import java.sql.SQLException

/** FilteredQuery - query with WHERE clause applied
  *
  * After .filter(), you can:
  * - map (projection)
  * - sortBy/orderBy
  * - take/drop (limit/offset)
  * - distinct
  * - groupBy
  * - count/sum/avg/min/max (aggregates)
  * - update (conditional update)
  * - delete (conditional delete)
  *
  * You cannot:
  * - filter again (already have WHERE)
  * - insert (doesn't make sense after filter)
  */
final class FilteredQuery[T](
  private[sorm] val tableName: String,
  private[sorm] val columns: List[String],
  private[sorm] val condition: ValueExpr,
  private[sorm] val _decoder: Decoder[T]
) extends Executable[T] {

  // ========== Executable Implementation ==========

  override def stmt: SelectStmt = SelectStmt(
    columns = columns.map(c => ExprColumn(ColumnRef(c))),
    from = TableRef(tableName),
    where = Some(condition)
  )

  override def decoder: Decoder[T] = _decoder

  // ========== SELECT Operations ==========

  // map is implemented via macro extension

  // sortBy is implemented via macro extension

  /** Limit number of results */
  def take(n: Int): LimitedQuery[T] = new LimitedQuery(
    stmt.copy(limit = Some(n)),
    _decoder
  )

  /** Skip number of results */
  def drop(n: Int): LimitedQuery[T] = new LimitedQuery(
    stmt.copy(offset = Some(n)),
    _decoder
  )

  /** Select distinct rows */
  def distinct: DistinctQuery[T] = new DistinctQuery(
    stmt.copy(distinct = true),
    _decoder
  )

  // ========== Aggregate Methods ==========

  // count, sum, avg, min, max are implemented via macro extension

  // ========== Write Operations ==========

  // update, delete are implemented via macro extension

  // ========== Internal Accessors ==========

  private[sorm] def getTableName: String = tableName
  private[sorm] def getColumns: List[String] = columns
  private[sorm] def getCondition: ValueExpr = condition
  private[sorm] def getDecoder: Decoder[T] = _decoder
}

object FilteredQuery {
  def apply[T](
    tableName: String,
    columns: List[String],
    condition: ValueExpr,
    decoder: Decoder[T]
  ): FilteredQuery[T] = new FilteredQuery(tableName, columns, condition, decoder)
}
