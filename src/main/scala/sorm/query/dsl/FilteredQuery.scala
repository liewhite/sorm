package sorm.query.dsl

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import sorm.query.dsl.SortNulls
import sorm.action.*
import sorm.`macro`.{QueryStepMacro, AggregateMacro}
import sorm.SelectOp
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
  * - count/sum/avg/min/max (aggregates via Aggregatable)
  * - update (conditional update)
  * - delete (conditional delete)
  *
  * You cannot:
  * - filter again (already have WHERE)
  * - insert (doesn't make sense after filter)
  */
final class FilteredQuery[T <: Product](
  private[sorm] val tableName: String,
  private[sorm] val columns: List[String],
  private[sorm] val condition: ValueExpr,
  private[sorm] val _decoder: Decoder[T],
  val dialect: Dialect
) extends Aggregatable[T] with SelectOp[T] {

  // ========== Aggregatable Implementation ==========

  type AggResult[R] = AggregateQuery[R]

  protected def aggTableName: String = tableName
  protected def aggWhereCondition: Option[ValueExpr] = Some(condition)
  protected def aggGroupByFields: List[String] = Nil

  protected def buildAggResult[R](stmt: SelectStmt, decoder: Decoder[R]): AggregateQuery[R] =
    AggregateQuery(stmt, decoder, dialect)

  // ========== Query Properties ==========

  def stmt: SelectStmt = SelectStmt(
    columns = columns.map(c => ExprColumn(ColumnRef(c))),
    from = TableRef(tableName),
    where = Some(condition)
  )

  def decoder: Decoder[T] = _decoder

  def sql: String = dialect.render(stmt).sql

  def sqlWithParams: String = dialect.render(stmt).inlinedSQL

  // ========== SELECT Operations ==========

  /** Map to different type - projection
    * 当投影为 tuple 时返回 NamedTuple，字段名来自投影表达式
    */
  transparent inline def map[R](inline f: T => R): MappedQuery[?] =
    ${ QueryStepMacro.mapFilteredImpl[T, R]('{ this }, 'f) }

  /** Sort by field ascending */
  inline def sortBy[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByFilteredImpl[T, R]('{ this }, 'f, '{ false }, '{ SortNulls.Default }) }

  /** Sort by field descending */
  inline def sortByDesc[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByFilteredImpl[T, R]('{ this }, 'f, '{ true }, '{ SortNulls.Default }) }

  /** Alias for sortBy */
  inline def orderBy[R](inline f: T => R): SortedQuery[T] =
    sortBy(f)

  /** Alias for sortByDesc */
  inline def orderByDesc[R](inline f: T => R): SortedQuery[T] =
    sortByDesc(f)

  /** Sort with NULL values first */
  inline def sortByNullsFirst[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByFilteredImpl[T, R]('{ this }, 'f, '{ false }, '{ SortNulls.NullsFirst }) }

  /** Sort with NULL values last */
  inline def sortByNullsLast[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByFilteredImpl[T, R]('{ this }, 'f, '{ false }, '{ SortNulls.NullsLast }) }

  /** Limit number of results */
  def take(n: Int): LimitedQuery[T] = new LimitedQuery(
    stmt.copy(limit = Some(n)),
    _decoder,
    dialect
  )

  /** Skip number of results */
  def drop(n: Int): LimitedQuery[T] = new LimitedQuery(
    stmt.copy(offset = Some(n)),
    _decoder,
    dialect
  )

  /** Select distinct rows */
  def distinct: DistinctQuery[T] = new DistinctQuery(
    stmt.copy(distinct = true),
    _decoder,
    dialect
  )

  /** Group by key */
  inline def groupBy[K](inline f: T => K): GroupedQuery[T, K] =
    ${ QueryStepMacro.groupByFilteredImpl[T, K]('{ this }, 'f) }

  // ========== Aggregate Methods (宏包装器，调用 Aggregatable 的运行时方法) ==========

  /** Sum of field */
  inline def sum[R](inline f: T => R): AggregateQuery[Option[BigDecimal]] =
    ${ AggregateMacro.sumFilteredImpl[T, R]('{ this }, 'f) }

  /** Average of field */
  inline def avg[R](inline f: T => R): AggregateQuery[Option[BigDecimal]] =
    ${ AggregateMacro.avgFilteredImpl[T, R]('{ this }, 'f) }

  /** Minimum value */
  inline def min[R](inline f: T => R): AggregateQuery[Option[R]] =
    ${ AggregateMacro.minFilteredImpl[T, R]('{ this }, 'f) }

  /** Maximum value */
  inline def max[R](inline f: T => R): AggregateQuery[Option[R]] =
    ${ AggregateMacro.maxFilteredImpl[T, R]('{ this }, 'f) }

  // ========== Write Operations ==========

  /** Update filtered records */
  inline def update(inline f: T => T): UpdateAction[T] =
    ${ QueryStepMacro.updateFilteredImpl[T]('{ this }, 'f) }

  /** Delete filtered records */
  def delete: DeleteAction[T] =
    DeleteAction[T](DeleteStmt(table = tableName, where = Some(condition)), dialect)

  // ========== Internal Accessors ==========

  private[sorm] def getTableName: String = tableName
  private[sorm] def getColumns: List[String] = columns
  private[sorm] def getCondition: ValueExpr = condition
  private[sorm] def getDecoder: Decoder[T] = _decoder
}

object FilteredQuery {
  def apply[T <: Product](
    tableName: String,
    columns: List[String],
    condition: ValueExpr,
    decoder: Decoder[T],
    dialect: Dialect
  ): FilteredQuery[T] = new FilteredQuery(tableName, columns, condition, decoder, dialect)
}
