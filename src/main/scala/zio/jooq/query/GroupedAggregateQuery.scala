package zio.jooq.query

import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import scala.jdk.CollectionConverters.*
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

/** GroupedAggregateQuery - result of grouped aggregate operations
  *
  * Returns a list of (key, value) pairs when executed.
  *
  * Example:
  * {{{
  * query[User].groupBy(_.department).count.execute  // ZIO[DbContext, SQLException, List[(String, Long)]]
  * query[User].groupBy(_.department).count.sql      // "SELECT department, COUNT(*) FROM users GROUP BY department"
  * }}}
  */
final class GroupedAggregateQuery[R](
  private[jooq] val queryBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[R],
  private[jooq] val dialect: SQLDialect
) {

  /** Get SQL string */
  def sql: String = QueryExecutor.getSQL(queryBuilder, dialect)

  /** Get SQL with inlined parameters */
  def sqlWithParams: String = QueryExecutor.getSQLWithParams(queryBuilder, dialect)

  /** Execute and return the list of grouped aggregate values */
  def execute: ZIO[DbContext, SQLException, List[R]] =
    ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val dsl = DSL.using(conn, ctx.dialect)
        val result = queryBuilder(dsl).fetch()
        result.asScala.toList.map { record =>
          decoder.decode(record, 0)
        }
      }
    }
}

object GroupedAggregateQuery {
  def apply[R](
    queryBuilder: DSLContext => ResultQuery[Record],
    decoder: Decoder[R],
    dialect: SQLDialect
  ): GroupedAggregateQuery[R] = new GroupedAggregateQuery(queryBuilder, decoder, dialect)
}
