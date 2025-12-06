package zio.jooq.query

import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import scala.jdk.CollectionConverters.*
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

/** AggregateQuery - result of aggregate operations
  *
  * Provides unified .sql / .execute pattern for aggregate results:
  * - Non-grouped aggregates: use .executeSingle
  * - Grouped aggregates: use .execute (returns List)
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

  /** Execute and return single value (for non-grouped aggregates) */
  def executeSingle: ZIO[DbContext, SQLException, R] =
    ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val dsl = DSL.using(conn, ctx.dialect)
        val result = queryBuilder(dsl).fetchOne()
        decoder.decode(result, 0)
      }
    }

  /** Execute and return list (for grouped aggregates) */
  def execute: ZIO[DbContext, SQLException, List[R]] =
    QueryExecutor.executeQuery(queryBuilder, decoder)
}

object AggregateQuery {
  def apply[R](
    queryBuilder: DSLContext => ResultQuery[Record],
    decoder: Decoder[R],
    dialect: SQLDialect
  ): AggregateQuery[R] = new AggregateQuery(queryBuilder, decoder, dialect)
}
