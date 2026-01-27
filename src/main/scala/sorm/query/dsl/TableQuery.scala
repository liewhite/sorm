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

/** TableQuery - base query type from query[T]
  *
  * This is the most fundamental query type, supporting all operations:
  * - filter/where
  * - map
  * - sortBy/orderBy
  * - take/drop (limit/offset)
  * - distinct
  * - groupBy
  * - count/sum/avg/min/max (aggregates via Aggregatable)
  * - insert/insertAll
  * - update (whole table - dangerous!)
  * - delete (whole table - dangerous!)
  *
  * @tparam T Entity type
  * @tparam D Dialect type, carried from Query[D]
  */
final class TableQuery[T <: Product, D <: Dialect](
  private[sorm] val tableName: String,
  private[sorm] val columns: List[String],
  private[sorm] val _decoder: Decoder[T],
  val dialect: D
) extends Aggregatable[T] with SelectOp[T] {

  // ========== Aggregatable Implementation ==========

  type AggResult[R] = AggregateQuery[R]

  protected def aggTableName: String = tableName
  protected def aggWhereCondition: Option[ValueExpr] = None
  protected def aggGroupByFields: List[String] = Nil

  protected def buildAggResult[R](stmt: SelectStmt, decoder: Decoder[R]): AggregateQuery[R] =
    AggregateQuery(stmt, decoder, dialect)

  // ========== Query Properties ==========

  def stmt: SelectStmt = SelectStmt(
    columns = columns.map(c => ExprColumn(ColumnRef(c))),
    from = TableRef(tableName)
  )

  def decoder: Decoder[T] = _decoder

  def sql: String = dialect.render(stmt).sql

  def sqlWithParams: String = dialect.render(stmt).inlinedSQL

  // ========== SELECT Operations ==========

  /** Filter records - adds WHERE clause */
  inline def filter(inline p: T => Boolean): FilteredQuery[T] =
    ${ QueryStepMacro.filterTableImpl[T, D]('{ this }, 'p) }

  /** Alias for filter */
  inline def where(inline p: T => Boolean): FilteredQuery[T] =
    filter(p)

  /** Map to different type - projection
    * 当投影为 tuple 时返回 NamedTuple，字段名来自投影表达式
    */
  transparent inline def map[R](inline f: T => R): MappedQuery[?] =
    ${ QueryStepMacro.mapTableImpl[T, D, R]('{ this }, 'f) }

  /** Sort by field ascending */
  inline def sortBy[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByTableImpl[T, D, R]('{ this }, 'f, '{ false }, '{ SortNulls.Default }) }

  /** Sort by field descending */
  inline def sortByDesc[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByTableImpl[T, D, R]('{ this }, 'f, '{ true }, '{ SortNulls.Default }) }

  /** Alias for sortBy */
  inline def orderBy[R](inline f: T => R): SortedQuery[T] =
    sortBy(f)

  /** Alias for sortByDesc */
  inline def orderByDesc[R](inline f: T => R): SortedQuery[T] =
    sortByDesc(f)

  /** Sort with NULL values first */
  inline def sortByNullsFirst[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByTableImpl[T, D, R]('{ this }, 'f, '{ false }, '{ SortNulls.NullsFirst }) }

  /** Sort with NULL values last */
  inline def sortByNullsLast[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByTableImpl[T, D, R]('{ this }, 'f, '{ false }, '{ SortNulls.NullsLast }) }

  /** Limit number of results */
  def take(n: Int): LimitedQuery[T] = new LimitedQuery(
    stmt.copy(limit = Some(n)),
    _decoder,
    dialect: Dialect
  )

  /** Skip number of results */
  def drop(n: Int): LimitedQuery[T] = new LimitedQuery(
    stmt.copy(offset = Some(n)),
    _decoder,
    dialect: Dialect
  )

  /** Select distinct rows */
  def distinct: DistinctQuery[T] = new DistinctQuery(
    stmt.copy(distinct = true),
    _decoder,
    dialect: Dialect
  )

  /** Group by key */
  inline def groupBy[K](inline f: T => K): GroupedQuery[T, K] =
    ${ QueryStepMacro.groupByTableImpl[T, D, K]('{ this }, 'f) }

  // ========== JOIN Operations ==========

  /** INNER JOIN with another table */
  def join[R <: Product, D2 <: Dialect](right: TableQuery[R, D2]): JoinBuilder[T, R] =
    new JoinBuilder(this, right, JoinType.Inner)

  /** LEFT JOIN with another table */
  def leftJoin[R <: Product, D2 <: Dialect](right: TableQuery[R, D2]): JoinBuilder[T, R] =
    new JoinBuilder(this, right, JoinType.Left)

  /** RIGHT JOIN with another table */
  def rightJoin[R <: Product, D2 <: Dialect](right: TableQuery[R, D2]): JoinBuilder[T, R] =
    new JoinBuilder(this, right, JoinType.Right)

  // ========== Aggregate Methods (宏包装器，调用 Aggregatable 的运行时方法) ==========

  /** Sum of field */
  inline def sum[R](inline f: T => R): AggregateQuery[Option[BigDecimal]] =
    ${ AggregateMacro.sumTableImpl[T, D, R]('{ this }, 'f) }

  /** Average of field */
  inline def avg[R](inline f: T => R): AggregateQuery[Option[BigDecimal]] =
    ${ AggregateMacro.avgTableImpl[T, D, R]('{ this }, 'f) }

  /** Minimum value */
  inline def min[R](inline f: T => R): AggregateQuery[Option[R]] =
    ${ AggregateMacro.minTableImpl[T, D, R]('{ this }, 'f) }

  /** Maximum value */
  inline def max[R](inline f: T => R): AggregateQuery[Option[R]] =
    ${ AggregateMacro.maxTableImpl[T, D, R]('{ this }, 'f) }

  // ========== Write Operations ==========

  /** Insert single record
    *
    * Returns InsertAction with the dialect type D from TableQuery.
    * Dialect-specific operations (e.g., onConflict, onDuplicateKeyUpdate) are available in DialectExtensions.
    */
  inline def insert(inline value: T): InsertAction[T, D] =
    ${ QueryStepMacro.insertTableImpl[T, D]('{ this }, 'value) }

  /** Insert multiple records */
  inline def insertAll(inline values: Iterable[T]): InsertAction[T, D] =
    ${ QueryStepMacro.insertAllTableImpl[T, D]('{ this }, 'values) }

  /** Update all records (dangerous!) */
  inline def update(inline f: T => T): UpdateAction[T] =
    ${ QueryStepMacro.updateTableImpl[T, D]('{ this }, 'f) }

  /** Delete all records (dangerous!) */
  def delete: DeleteAction[T] =
    DeleteAction[T](DeleteStmt(table = tableName, where = None), dialect)

  // ========== Internal Accessors ==========

  private[sorm] def getTableName: String = tableName
  private[sorm] def getColumns: List[String] = columns
  private[sorm] def getDecoder: Decoder[T] = _decoder
}

object TableQuery {
  def apply[T <: Product, D <: Dialect](
    tableName: String,
    columns: List[String],
    decoder: Decoder[T],
    dialect: D
  ): TableQuery[T, D] = new TableQuery[T, D](tableName, columns, decoder, dialect)
}
