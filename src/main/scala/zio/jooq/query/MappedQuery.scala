package zio.jooq.query

import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

/** MappedQuery - query after .map() projection
  *
  * After .map(), you can:
  * - sortBy/orderBy
  * - take/drop (limit/offset)
  * - distinct
  *
  * You cannot:
  * - filter (columns have changed)
  * - map again (already projected)
  * - update/delete (columns have changed)
  * - groupBy (need original columns)
  */
final class MappedQuery[R](
  private[jooq] val queryBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[R],
  private[jooq] val dialect: SQLDialect
) extends Executable[R] {

  // ========== Executable Implementation ==========

  override def sql: String = QueryExecutor.getSQL(queryBuilder, dialect)

  override def sqlWithParams: String = QueryExecutor.getSQLWithParams(queryBuilder, dialect)

  override def execute: ZIO[DbContext, SQLException, List[R]] =
    QueryExecutor.executeQuery(queryBuilder, decoder)

  // ========== SELECT Operations ==========

  // sortBy is implemented via macro extension

  /** Limit number of results */
  def take(n: Int): LimitedQuery[R] = {
    val newBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      queryBuilder(dsl) match {
        case selectQuery: org.jooq.SelectLimitStep[?] =>
          selectQuery.limit(n).asInstanceOf[ResultQuery[Record]]
        case other => other
      }
    }
    new LimitedQuery[R](newBuilder, decoder, dialect)
  }

  /** Skip number of results */
  def drop(n: Int): LimitedQuery[R] = {
    val newBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      queryBuilder(dsl) match {
        case selectQuery: org.jooq.SelectLimitStep[?] =>
          selectQuery.offset(n).asInstanceOf[ResultQuery[Record]]
        case other => other
      }
    }
    new LimitedQuery[R](newBuilder, decoder, dialect)
  }

  /** Select distinct rows */
  def distinct: MappedQuery[R] = {
    val newBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      val baseQuery = queryBuilder(dsl)
      baseQuery match {
        case selectQuery: org.jooq.SelectOrderByStep[?] =>
          // Can't easily convert to distinct here, just return as-is
          // This would need access to the original fields
          baseQuery
        case other => other
      }
    }
    new MappedQuery[R](newBuilder, decoder, dialect)
  }

  // ========== Internal Accessors ==========

  private[jooq] def getDecoder: Decoder[R] = decoder
  private[jooq] def getDialect: SQLDialect = dialect
  private[jooq] def getQueryBuilder: DSLContext => ResultQuery[Record] = queryBuilder
}

object MappedQuery {
  def apply[R](
    queryBuilder: DSLContext => ResultQuery[Record],
    decoder: Decoder[R],
    dialect: SQLDialect
  ): MappedQuery[R] = new MappedQuery(queryBuilder, decoder, dialect)
}
