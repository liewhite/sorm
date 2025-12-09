package sorm.query

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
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
  private[sorm] val _decoder: Decoder[R]
) extends Executable[R] {

  // ========== Executable Implementation ==========

  override def stmt: SelectStmt = baseStmt

  override def decoder: Decoder[R] = _decoder

  // ========== SELECT Operations ==========

  // sortBy is implemented via macro extension

  /** Limit number of results */
  def take(n: Int): LimitedQuery[R] = new LimitedQuery(
    baseStmt.copy(limit = Some(n)),
    _decoder
  )

  /** Skip number of results */
  def drop(n: Int): LimitedQuery[R] = new LimitedQuery(
    baseStmt.copy(offset = Some(n)),
    _decoder
  )

  /** Select distinct rows */
  def distinct: DistinctQuery[R] = new DistinctQuery(
    baseStmt.copy(distinct = true),
    _decoder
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
    decoder: Decoder[R]
  ): MappedQuery[R] = {
    val stmt = SelectStmt(
      columns = selectedColumns.map(c => ExprColumn(ColumnRef(c))),
      from = TableRef(tableName),
      where = condition
    )
    new MappedQuery(stmt, decoder)
  }

  /** 直接从 SelectStmt 创建 MappedQuery */
  def fromStmt[R](
    stmt: SelectStmt,
    decoder: Decoder[R]
  ): MappedQuery[R] = new MappedQuery(stmt, decoder)
}
