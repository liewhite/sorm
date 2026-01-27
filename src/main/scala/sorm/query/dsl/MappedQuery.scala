package sorm.query.dsl

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import sorm.query.dsl.SortNulls
import sorm.`macro`.QueryStepMacro
import sorm.SelectOp
import zio.*
import java.sql.SQLException

/** MappedQuery - query after .map() projection
  *
  * After .map(), you can:
  * - sortBy/orderBy
  * - take/drop (limit/offset)
  * - distinct
  *
  * You cannot:
  * - filter (columns have changed)
  * - map again (already projected)
  * - update/delete (columns have changed)
  * - groupBy (need original columns)
  */
final class MappedQuery[R](
  private val baseStmt: SelectStmt,
  private[sorm] val _decoder: Decoder[R],
  val dialect: Dialect
) extends SelectOp[R] {

  // ========== Query Properties ==========

  def stmt: SelectStmt = baseStmt

  def decoder: Decoder[R] = _decoder

  def sql: String = dialect.render(stmt).sql

  def sqlWithParams: String = dialect.render(stmt).inlinedSQL

  // ========== SELECT Operations ==========

  /** Sort by field ascending */
  inline def sortBy[S](inline f: R => S): SortedQuery[R] =
    ${ QueryStepMacro.sortByMappedImpl[R, S]('{ this }, 'f, '{ false }, '{ SortNulls.Default }) }

  /** Sort by field descending */
  inline def sortByDesc[S](inline f: R => S): SortedQuery[R] =
    ${ QueryStepMacro.sortByMappedImpl[R, S]('{ this }, 'f, '{ true }, '{ SortNulls.Default }) }

  /** Alias for sortBy */
  inline def orderBy[S](inline f: R => S): SortedQuery[R] =
    sortBy(f)

  /** Alias for sortByDesc */
  inline def orderByDesc[S](inline f: R => S): SortedQuery[R] =
    sortByDesc(f)

  /** Limit number of results */
  def take(n: Int): LimitedQuery[R] = new LimitedQuery(
    baseStmt.copy(limit = Some(n)),
    _decoder,
    dialect
  )

  /** Skip number of results */
  def drop(n: Int): LimitedQuery[R] = new LimitedQuery(
    baseStmt.copy(offset = Some(n)),
    _decoder,
    dialect
  )

  /** Select distinct rows */
  def distinct: DistinctQuery[R] = new DistinctQuery(
    baseStmt.copy(distinct = true),
    _decoder,
    dialect
  )

  // ========== Internal Accessors ==========

  private[sorm] def getBaseStmt: SelectStmt = baseStmt
  private[sorm] def getDecoder: Decoder[R] = _decoder
}

object MappedQuery {
  /** 从表名、列名、条件创建 MappedQuery */
  def apply[R](
    tableName: String,
    selectedColumns: List[String],
    condition: Option[ValueExpr],
    decoder: Decoder[R],
    dialect: Dialect
  ): MappedQuery[R] = {
    val stmt = SelectStmt(
      columns = selectedColumns.map(c => ExprColumn(ColumnRef(c))),
      from = TableRef(tableName),
      where = condition
    )
    new MappedQuery(stmt, decoder, dialect)
  }

  /** 直接从 SelectStmt 创建 MappedQuery - 用于 JOIN 等场景 */
  def fromStmt[R](
    stmt: SelectStmt,
    decoder: Decoder[R],
    dialect: Dialect
  ): MappedQuery[R] = new MappedQuery(stmt, decoder, dialect)
}
