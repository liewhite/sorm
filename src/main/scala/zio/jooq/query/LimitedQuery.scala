package zio.jooq.query

import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

/** LimitedQuery - query after .take()/.drop() pagination
  *
  * After .take()/.drop(), you can:
  * - take/drop again (to modify limit/offset)
  *
  * You cannot:
  * - filter
  * - map
  * - sortBy
  * - distinct
  * - groupBy
  * - update/delete
  */
final class LimitedQuery[T](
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

  /** Override limit */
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

  /** Override offset */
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

object LimitedQuery {
  def apply[T](
    queryBuilder: DSLContext => ResultQuery[Record],
    decoder: Decoder[T],
    dialect: SQLDialect
  ): LimitedQuery[T] = new LimitedQuery(queryBuilder, decoder, dialect)
}
