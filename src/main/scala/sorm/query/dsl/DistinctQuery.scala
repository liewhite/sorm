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
  private[sorm] val _decoder: Decoder[T],
  val dialect: Dialect
) extends SelectOp[T] {

  // ========== Query Properties ==========

  def stmt: SelectStmt = _stmt

  def decoder: Decoder[T] = _decoder

  def sql: String = dialect.render(stmt).sql

  def sqlWithParams: String = dialect.render(stmt).inlinedSQL

  // ========== SELECT Operations ==========

  /** Sort by field ascending */
  inline def sortBy[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByDistinctImpl[T, R]('{ this }, 'f, '{ false }, '{ SortNulls.Default }) }

  /** Sort by field descending */
  inline def sortByDesc[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByDistinctImpl[T, R]('{ this }, 'f, '{ true }, '{ SortNulls.Default }) }

  /** Alias for sortBy */
  inline def orderBy[R](inline f: T => R): SortedQuery[T] =
    sortBy(f)

  /** Alias for sortByDesc */
  inline def orderByDesc[R](inline f: T => R): SortedQuery[T] =
    sortByDesc(f)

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

object DistinctQuery {
  def apply[T](
    stmt: SelectStmt,
    decoder: Decoder[T],
    dialect: Dialect
  ): DistinctQuery[T] = new DistinctQuery(stmt, decoder, dialect)
}
