package sorm.query

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import zio.*
import java.sql.SQLException

/** DistinctQuery - query after .distinct()
  *
  * After .distinct(), you can:
  * - sortBy/orderBy
  * - take/drop (limit/offset)
  *
  * You cannot:
  * - filter (should be done before distinct)
  * - map
  * - distinct again
  * - groupBy
  * - update/delete
  */
final class DistinctQuery[T](
  private[sorm] val _stmt: SelectStmt,
  private[sorm] val _decoder: Decoder[T]
) extends Executable[T] {

  // ========== Executable Implementation ==========

  override def stmt: SelectStmt = _stmt

  override def decoder: Decoder[T] = _decoder

  // ========== SELECT Operations ==========

  // sortBy is implemented via macro extension

  /** Limit number of results */
  def take(n: Int): LimitedQuery[T] = new LimitedQuery(
    _stmt.copy(limit = Some(n)),
    _decoder
  )

  /** Skip number of results */
  def drop(n: Int): LimitedQuery[T] = new LimitedQuery(
    _stmt.copy(offset = Some(n)),
    _decoder
  )

  // ========== Internal Accessors ==========

  private[sorm] def getDecoder: Decoder[T] = _decoder
}

object DistinctQuery {
  def apply[T](
    stmt: SelectStmt,
    decoder: Decoder[T]
  ): DistinctQuery[T] = new DistinctQuery(stmt, decoder)
}
