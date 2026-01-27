package sorm.query.dsl

import sorm.ast.*
import sorm.codec.Decoder
import sorm.dialect.Dialect
import sorm.AggregateOp

/** AggregateQuery - result of non-grouped aggregate operations (count, sum, avg, min, max)
  *
  * Returns a single scalar value when executed.
  *
  * Example:
  * {{{
  * query[User].count.execute        // ZIO[DbContext[Dialect], SQLException, Long]
  * query[User].sum(_.age).execute   // ZIO[DbContext[Dialect], SQLException, Option[BigDecimal]]
  * }}}
  */
final class AggregateQuery[R](
  private[sorm] val _stmt: SelectStmt,
  val _decoder: Decoder[R],
  val dialect: Dialect
) extends AggregateOp[R] {

  /** Get the underlying SelectStmt AST */
  def stmt: SelectStmt = _stmt

  /** Get SQL string */
  def sql: String = dialect.render(_stmt).sql

  /** Get SQL with inlined parameters */
  def sqlWithParams: String = dialect.render(_stmt).inlinedSQL
}

object AggregateQuery {
  def apply[R](
    stmt: SelectStmt,
    decoder: Decoder[R],
    dialect: Dialect
  ): AggregateQuery[R] = new AggregateQuery(stmt, decoder, dialect)
}
