package sorm.query.dsl

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import sorm.SelectOp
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
  val dialect: Dialect
) extends SelectOp[T] {

  // ========== Query Properties ==========

  def stmt: SelectStmt = _stmt

  def decoder: Decoder[T] = _decoder

  def sql: String = dialect.render(stmt).sql

  def sqlWithParams: String = dialect.render(stmt).inlinedSQL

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
