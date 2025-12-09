package sorm.query

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import zio.*
import java.sql.SQLException

/** AggregateQuery - result of non-grouped aggregate operations (count, sum, avg, min, max)
  *
  * Returns a single scalar value when executed.
  *
  * Example:
  * {{{
  * query[User].count.execute        // ZIO[DbContext, SQLException, Long]
  * query[User].sum(_.age).execute   // ZIO[DbContext, SQLException, Option[BigDecimal]]
  * }}}
  */
final class AggregateQuery[R](
  private[sorm] val _stmt: SelectStmt,
  private[sorm] val _decoder: Decoder[R]
) {

  /** Get the underlying SelectStmt AST */
  def stmt: SelectStmt = _stmt

  /** Get SQL string (requires dialect from context) */
  def sql(using dialect: Dialect): String = dialect.render(_stmt).sql

  /** Get SQL with inlined parameters (requires dialect from context) */
  def sqlWithParams(using dialect: Dialect): String = dialect.render(_stmt).inlinedSQL

  /** Execute and return the single aggregate value
    *
    * Note: For aggregate queries (COUNT, SUM, AVG, MIN, MAX), SQL always returns
    * exactly one row. COUNT returns 0 for empty tables, while SUM/AVG/MIN/MAX
    * return NULL for empty tables. The Decoder handles null values appropriately:
    * - Long for COUNT: always returns a value
    * - Option[BigDecimal] for SUM/AVG: None for empty tables
    * - Option[R] for MIN/MAX: None for empty tables
    */
  def execute: ZIO[DbContext, SQLException, R] =
    ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val rendered = ctx.dialect.render(_stmt)
        val ps = conn.prepareStatement(rendered.sql)
        try {
          QueryExecutor.setParameters(ps, rendered.params)
          val rs = ps.executeQuery()
          try {
            if rs.next() then _decoder.decode(rs, 0)
            else throw new SQLException("Aggregate query returned no rows")
          } finally rs.close()
        } finally ps.close()
      }
    }
}

object AggregateQuery {
  def apply[R](
    stmt: SelectStmt,
    decoder: Decoder[R]
  ): AggregateQuery[R] = new AggregateQuery(stmt, decoder)
}
