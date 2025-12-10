package sorm.query

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.DialectType
import sorm.dialect.Dialect
import sorm.`macro`.AggregateMacro
import zio.*
import java.sql.SQLException

/** GroupedAggregateQuery - result of grouped aggregate operations
  *
  * Returns a list of (key, value) pairs when executed.
  *
  * Example:
  * {{{
  * query[User].groupBy(_.department).count.execute  // ZIO[DbContext[DialectType], SQLException, List[(String, Long)]]
  * query[User].groupBy(_.department).count.sql      // "SELECT department, COUNT(*) FROM users GROUP BY department"
  * }}}
  */
final class GroupedAggregateQuery[R](
  private[sorm] val _stmt: SelectStmt,
  private[sorm] val _decoder: Decoder[R]
) {

  /** Get the underlying SelectStmt AST */
  def stmt: SelectStmt = _stmt

  /** Get SQL string (requires dialect from context) */
  def sql(using dialect: Dialect): String = dialect.render(_stmt).sql

  /** Get SQL with inlined parameters (requires dialect from context) */
  def sqlWithParams(using dialect: Dialect): String = dialect.render(_stmt).inlinedSQL

  /** Execute and return the list of grouped aggregate values */
  def execute: ZIO[DbContext[DialectType], SQLException, List[R]] =
    QueryExecutor.executeGroupedAggregate(_stmt, _decoder)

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
    decoder: Decoder[R]
  ): GroupedAggregateQuery[R] = new GroupedAggregateQuery(stmt, decoder)
}
