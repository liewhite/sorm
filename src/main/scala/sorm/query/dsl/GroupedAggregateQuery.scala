package sorm.query.dsl

import sorm.ast.*
import sorm.codec.Decoder
import sorm.dialect.Dialect
import sorm.`macro`.AggregateMacro
import sorm.GroupedAggregateOp

/** GroupedAggregateQuery - result of grouped aggregate operations
  *
  * Returns a list of (key, value) pairs when executed.
  *
  * Example:
  * {{{
  * query[User].groupBy(_.department).count.execute  // ZIO[DbContext[Dialect], SQLException, List[(String, Long)]]
  * query[User].groupBy(_.department).count.sql      // "SELECT department, COUNT(*) FROM users GROUP BY department"
  * }}}
  */
final class GroupedAggregateQuery[R](
  private[sorm] val _stmt: SelectStmt,
  val _decoder: Decoder[R],
  val dialect: Dialect
) extends GroupedAggregateOp[R] {

  /** Get the underlying SelectStmt AST */
  def stmt: SelectStmt = _stmt

  /** Get SQL string */
  def sql: String = dialect.render(_stmt).sql

  /** Get SQL with inlined parameters */
  def sqlWithParams: String = dialect.render(_stmt).inlinedSQL

  /** Add type-safe HAVING clause
    *
    * Example:
    * {{{
    * query[Order]
    *   .groupBy(_.customerId)
    *   .sum(_.amount)
    *   .having((customerId, totalAmount) => totalAmount > 1000)
    *   .execute
    * }}}
    */
  inline def having(inline predicate: R => Boolean): GroupedAggregateQuery[R] =
    ${ AggregateMacro.havingImpl[R]('{ this }, 'predicate) }
}

object GroupedAggregateQuery {
  def apply[R](
    stmt: SelectStmt,
    decoder: Decoder[R],
    dialect: Dialect
  ): GroupedAggregateQuery[R] = new GroupedAggregateQuery(stmt, decoder, dialect)
}
