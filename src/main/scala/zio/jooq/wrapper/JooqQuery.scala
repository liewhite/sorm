package zio.jooq.wrapper

import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import javax.sql.DataSource
import java.sql.SQLException
import scala.jdk.CollectionConverters.*
import zio.jooq.codec.Decoder

/** Query Wrapper - generated at compile time, carries dialect */
final class JooqQuery[T](
  private[jooq] val queryBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[T],
  private[jooq] val dialect: SQLDialect
) {

  /** Get SQL string - pure function, no parameters needed */
  def sql: String = {
    val dsl = DSL.using(dialect)
    queryBuilder(dsl).getSQL
  }

  /** Get SQL with inlined parameters (for debugging) */
  def sqlWithParams: String = {
    val dsl = DSL.using(dialect)
    queryBuilder(dsl).getSQL(org.jooq.conf.ParamType.INLINED)
  }

  /** Execute query - only needs DataSource */
  def execute: ZIO[DataSource, SQLException, List[T]] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          val dsl = DSL.using(conn, dialect)
          val result = queryBuilder(dsl).fetch()
          result.asScala.toList.zipWithIndex.map { case (r, _) =>
            decoder.decode(r, 0)
          }
        } finally {
          conn.close()
        }
      }.refineToOrDie[SQLException]
    }

  /** Execute and return single record */
  def executeSingle: ZIO[DataSource, SQLException, T] =
    execute.flatMap {
      case head :: Nil => ZIO.succeed(head)
      case Nil         => ZIO.fail(new SQLException("Expected single result but got none"))
      case results     => ZIO.fail(new SQLException(s"Expected single result but got ${results.size}"))
    }

  /** Execute and return Option */
  def executeOption: ZIO[DataSource, SQLException, Option[T]] =
    execute.map(_.headOption)

  /** Execute aggregate query returning a single value */
  def executeAggregate[R](aggQuery: DSLContext => ResultQuery[Record], resultDecoder: Decoder[R]): ZIO[DataSource, SQLException, R] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          val dsl = DSL.using(conn, dialect)
          val result = aggQuery(dsl).fetchOne()
          resultDecoder.decode(result, 0)
        } finally {
          conn.close()
        }
      }.refineToOrDie[SQLException]
    }

  /** Internal: Create new query with modified builder */
  private[jooq] def withBuilder[R](
    newBuilder: DSLContext => ResultQuery[Record],
    newDecoder: Decoder[R]
  ): JooqQuery[R] =
    new JooqQuery[R](newBuilder, newDecoder, dialect)

  /** Internal: Access the underlying query builder */
  private[jooq] def getQueryBuilder: DSLContext => ResultQuery[Record] = queryBuilder

  /** Internal: Access the decoder */
  private[jooq] def getDecoder: Decoder[T] = decoder

  /** Internal: Access the dialect */
  private[jooq] def getDialect: SQLDialect = dialect
}

object JooqQuery {

  /** Create a new query wrapper */
  def apply[T](
    queryBuilder: DSLContext => ResultQuery[Record],
    decoder: Decoder[T],
    dialect: SQLDialect
  ): JooqQuery[T] = new JooqQuery(queryBuilder, decoder, dialect)
}
