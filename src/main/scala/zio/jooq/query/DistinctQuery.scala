package zio.jooq.query

import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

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
  private[jooq] val queryBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[T],
  private[jooq] val dialect: SQLDialect
) extends Executable[T] {

  // ========== Executable Implementation ==========

  override def sql: String = QueryExecutor.getSQL(queryBuilder, dialect)

  override def sqlWithParams: String = QueryExecutor.getSQLWithParams(queryBuilder, dialect)

  override def execute: ZIO[DbContext, SQLException, List[T]] =
    QueryExecutor.executeQuery(queryBuilder, decoder)

  // ========== SELECT Operations ==========

  // sortBy is implemented via macro extension

  /** Limit number of results */
  def take(n: Int): LimitedQuery[T] = {
    val newBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      queryBuilder(dsl) match {
        case selectQuery: org.jooq.SelectLimitStep[?] =>
          selectQuery.limit(n).asInstanceOf[ResultQuery[Record]]
        case other => other
      }
    }
    new LimitedQuery[T](newBuilder, decoder, dialect)
  }

  /** Skip number of results */
  def drop(n: Int): LimitedQuery[T] = {
    val newBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      queryBuilder(dsl) match {
        case selectQuery: org.jooq.SelectLimitStep[?] =>
          selectQuery.offset(n).asInstanceOf[ResultQuery[Record]]
        case other => other
      }
    }
    new LimitedQuery[T](newBuilder, decoder, dialect)
  }

  // ========== Internal Accessors ==========

  private[jooq] def getDecoder: Decoder[T] = decoder
  private[jooq] def getDialect: SQLDialect = dialect
  private[jooq] def getQueryBuilder: DSLContext => ResultQuery[Record] = queryBuilder
}

object DistinctQuery {
  def apply[T](
    queryBuilder: DSLContext => ResultQuery[Record],
    decoder: Decoder[T],
    dialect: SQLDialect
  ): DistinctQuery[T] = new DistinctQuery(queryBuilder, decoder, dialect)
}
