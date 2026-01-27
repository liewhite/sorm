package sorm.query.dsl

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import sorm.SelectOp
import zio.*
import java.sql.SQLException

/** SortedQuery - query after .sortBy() ordering
  *
  * After .sortBy(), you can:
  * - take/drop (limit/offset)
  *
  * You cannot:
  * - filter (should be done before sorting)
  * - map (should be done before sorting)
  * - sortBy again (already sorted)
  * - distinct
  * - groupBy
  * - update/delete
  */
final class SortedQuery[T](
  private[sorm] val _stmt: SelectStmt,
  private[sorm] val _decoder: Decoder[T],
  val dialect: Dialect
) extends SelectOp[T] {

  // ========== Query Properties ==========

  def stmt: SelectStmt = _stmt

  def decoder: Decoder[T] = _decoder

  def sql: String = dialect.render(stmt).sql

  def sqlWithParams: String = dialect.render(stmt).inlinedSQL

  // ========== SELECT Operations ==========

  /** Limit number of results */
  def take(n: Int): LimitedQuery[T] = new LimitedQuery(
    _stmt.copy(limit = Some(n)),
    _decoder,
    dialect
  )

  /** Skip number of results */
  def drop(n: Int): LimitedQuery[T] = new LimitedQuery(
    _stmt.copy(offset = Some(n)),
    _decoder,
    dialect
  )

  // ========== Internal Accessors ==========

  private[sorm] def getDecoder: Decoder[T] = _decoder
}

object SortedQuery {
  def apply[T](
    stmt: SelectStmt,
    decoder: Decoder[T],
    dialect: Dialect
  ): SortedQuery[T] = new SortedQuery(stmt, decoder, dialect)
}
