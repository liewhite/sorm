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

/** JoinedQuery - represents a JOIN between two tables
  *
  * Returns tuples of (L, R) where L is the left table type and R is the right table type.
  *
  * Example:
  * {{{
  * query[User]
  *   .join(query[Order])
  *   .on((u, o) => u.id === o.userId)
  *   .filter((u, o) => o.total > 100)
  *   .map((u, o) => (u.name, o.total))
  *   .execute
  * }}}
  */
final class JoinedQuery[L <: Product, R <: Product](
  private[sorm] val _stmt: SelectStmt,
  private[sorm] val leftDecoder: Decoder[L],
  private[sorm] val rightDecoder: Decoder[R],
  private[sorm] val leftColumns: List[String],
  private[sorm] val rightColumns: List[String],
  val dialect: Dialect
) extends SelectOp[(L, R)] {

  // ========== Query Properties ==========

  def stmt: SelectStmt = _stmt

  def decoder: Decoder[(L, R)] = new Decoder[(L, R)] {
    override def arity: Int = leftDecoder.arity + rightDecoder.arity

    override def decode(rs: java.sql.ResultSet, offset: Int): (L, R) = {
      val left = leftDecoder.decode(rs, offset)
      val right = rightDecoder.decode(rs, offset + leftDecoder.arity)
      (left, right)
    }
  }

  def sql: String = dialect.render(stmt).sql

  def sqlWithParams: String = dialect.render(stmt).inlinedSQL

  // ========== SELECT Operations ==========

  /** Filter joined results */
  inline def filter(inline p: (L, R) => Boolean): JoinedQuery[L, R] =
    ${ QueryStepMacro.filterJoinedImpl[L, R]('{ this }, 'p) }

  /** Map joined results to different type
    * 当投影为 tuple 时返回 NamedTuple，字段名来自投影表达式
    */
  transparent inline def map[T](inline f: (L, R) => T): MappedQuery[?] =
    ${ QueryStepMacro.mapJoinedImpl[L, R, T]('{ this }, 'f) }

  /** Sort by field */
  inline def sortBy[T](inline f: (L, R) => T): SortedQuery[(L, R)] =
    ${ QueryStepMacro.sortByJoinedImpl[L, R, T]('{ this }, 'f, '{ false }, '{ SortNulls.Default }) }

  /** Sort by field descending */
  inline def sortByDesc[T](inline f: (L, R) => T): SortedQuery[(L, R)] =
    ${ QueryStepMacro.sortByJoinedImpl[L, R, T]('{ this }, 'f, '{ true }, '{ SortNulls.Default }) }

  /** Limit number of results */
  def take(n: Int): LimitedQuery[(L, R)] = new LimitedQuery(
    _stmt.copy(limit = Some(n)),
    decoder,
    dialect
  )

  /** Skip number of results */
  def drop(n: Int): LimitedQuery[(L, R)] = new LimitedQuery(
    _stmt.copy(offset = Some(n)),
    decoder,
    dialect
  )

  /** Select distinct rows */
  def distinct: DistinctQuery[(L, R)] = new DistinctQuery(
    _stmt.copy(distinct = true),
    decoder,
    dialect
  )

  // ========== Internal Accessors ==========

  private[sorm] def getStmt: SelectStmt = _stmt
  private[sorm] def getLeftColumns: List[String] = leftColumns
  private[sorm] def getRightColumns: List[String] = rightColumns
}

object JoinedQuery {
  def apply[L <: Product, R <: Product](
    stmt: SelectStmt,
    leftDecoder: Decoder[L],
    rightDecoder: Decoder[R],
    leftColumns: List[String],
    rightColumns: List[String],
    dialect: Dialect
  ): JoinedQuery[L, R] = new JoinedQuery(stmt, leftDecoder, rightDecoder, leftColumns, rightColumns, dialect)
}
