package sorm.query

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import zio.*
import java.sql.SQLException

/** TableQuery - base query type from query[T]
  *
  * This is the most fundamental query type, supporting all operations:
  * - filter/where
  * - map
  * - sortBy/orderBy
  * - take/drop (limit/offset)
  * - distinct
  * - groupBy
  * - count/sum/avg/min/max (aggregates)
  * - insert/insertAll
  * - update (whole table - dangerous!)
  * - delete (whole table - dangerous!)
  */
final class TableQuery[T](
  private[sorm] val tableName: String,
  private[sorm] val columns: List[String],
  private[sorm] val _decoder: Decoder[T]
) extends Executable[T] {

  // ========== Executable Implementation ==========

  override def stmt: SelectStmt = SelectStmt(
    columns = columns.map(c => ExprColumn(ColumnRef(c))),
    from = TableRef(tableName)
  )

  override def decoder: Decoder[T] = _decoder

  // ========== SELECT Operations ==========

  /** Filter records - adds WHERE clause
    *
    * Note: This method is implemented by macro to parse the predicate.
    * The actual filtering logic is generated at compile time.
    */
  // filter is implemented via macro extension in package.scala

  /** Map to different type - projection
    *
    * Note: This method is implemented by macro to parse the projection.
    */
  // map is implemented via macro extension in package.scala

  /** Sort by field ascending */
  // sortBy is implemented via macro extension in package.scala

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

  // ========== Aggregate Methods (return AggregateQuery) ==========

  // count, sum, avg, min, max are implemented via macro extension

  // ========== Write Operations ==========

  // insert, insertAll, update, delete are implemented via macro extension

  // ========== Internal Accessors ==========

  private[sorm] def getTableName: String = tableName
  private[sorm] def getColumns: List[String] = columns
  private[sorm] def getDecoder: Decoder[T] = _decoder
}

object TableQuery {
  def apply[T](
    tableName: String,
    columns: List[String],
    decoder: Decoder[T]
  ): TableQuery[T] = new TableQuery(tableName, columns, decoder)
}
