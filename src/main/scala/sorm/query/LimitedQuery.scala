package sorm.query

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import zio.*
import java.sql.SQLException

/** LimitedQuery - query after .take()/.drop() pagination
  *
  * After .take()/.drop(), you can:
  * - take/drop again (to modify limit/offset)
  *
  * You cannot:
  * - filter
  * - map
  * - sortBy
  * - distinct
  * - groupBy
  * - update/delete
  */
final class LimitedQuery[T](
  private[sorm] val _stmt: SelectStmt,
  private[sorm] val _decoder: Decoder[T],
  override val dialect: Dialect
) extends Executable[T] {

  // ========== Executable Implementation ==========

  override def stmt: SelectStmt = _stmt

  override def decoder: Decoder[T] = _decoder

  // ========== SELECT Operations ==========

  /** Override limit */
  def take(n: Int): LimitedQuery[T] = new LimitedQuery(
    _stmt.copy(limit = Some(n)),
    _decoder,
    dialect
  )

  /** Override offset */
  def drop(n: Int): LimitedQuery[T] = new LimitedQuery(
    _stmt.copy(offset = Some(n)),
    _decoder,
    dialect
  )

  // ========== Internal Accessors ==========

  private[sorm] def getDecoder: Decoder[T] = _decoder
}

object LimitedQuery {
  def apply[T](
    stmt: SelectStmt,
    decoder: Decoder[T],
    dialect: Dialect
  ): LimitedQuery[T] = new LimitedQuery(stmt, decoder, dialect)
}
