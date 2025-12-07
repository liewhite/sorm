package zio.jooq.query

import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import scala.jdk.CollectionConverters.*
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

/** AggregateQuery - result of non-grouped aggregate operations (count, sum, avg, min, max)
  *
  * Returns a single scalar value when executed.
  *
  * Example:
  * {{{
  * query[User].count.execute        // ZIO[DbContext, SQLException, Long]
  * query[User].sum(_.age).execute   // ZIO[DbContext, SQLException, BigDecimal]
  * }}}
  */
final class AggregateQuery[R](
  private[jooq] val queryBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[R],
  private[jooq] val dialect: SQLDialect
) {

  /** Get SQL string */
  def sql: String = QueryExecutor.getSQL(queryBuilder, dialect)

  /** Get SQL with inlined parameters */
  def sqlWithParams: String = QueryExecutor.getSQLWithParams(queryBuilder, dialect)

  /** Execute and return the single aggregate value
    *
    * Note: For aggregate queries (COUNT, SUM, AVG, MIN, MAX), SQL always returns
    * exactly one row. COUNT returns 0 for empty tables, while SUM/AVG/MIN/MAX
    * return NULL for empty tables. The Decoder handles null values appropriately:
    * - Numeric types (Long, Int, etc.): null becomes 0
    * - BigDecimal/BigInt: null becomes null (use Option[BigDecimal] if needed)
    */
  def execute: ZIO[DbContext, SQLException, R] =
    ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val dsl = DSL.using(conn, ctx.dialect)
        queryBuilder(dsl).fetchOne()
      }.flatMap { result =>
        if (result == null) {
          ZIO.fail(new SQLException("Aggregate query unexpectedly returned no rows"))
        } else {
          ZIO.succeed(decoder.decode(result, 0))
        }
      }
    }
}

object AggregateQuery {
  def apply[R](
    queryBuilder: DSLContext => ResultQuery[Record],
    decoder: Decoder[R],
    dialect: SQLDialect
  ): AggregateQuery[R] = new AggregateQuery(queryBuilder, decoder, dialect)
}
