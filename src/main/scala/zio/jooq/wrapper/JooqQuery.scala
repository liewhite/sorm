package zio.jooq.wrapper

import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import javax.sql.DataSource
import java.sql.SQLException
import scala.jdk.CollectionConverters.*
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

import org.jooq.Condition

/** Query Wrapper - generated at compile time, carries dialect */
final class JooqQuery[T](
  private[jooq] val queryBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[T],
  private[jooq] val dialect: SQLDialect,
  private[jooq] val tableName: String = "",
  private[jooq] val whereCondition: Option[DSLContext => Condition] = None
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

  /** Execute query using DbContext - works in both normal and transactional mode */
  def execute: ZIO[DbContext, SQLException, List[T]] =
    ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val dsl = DSL.using(conn, ctx.dialect)
        val result = queryBuilder(dsl).fetch()
        result.asScala.toList.zipWithIndex.map { case (r, _) =>
          decoder.decode(r, 0)
        }
      }
    }

  /** Execute and return single record */
  def executeSingle: ZIO[DbContext, SQLException, T] =
    execute.flatMap {
      case head :: Nil => ZIO.succeed(head)
      case Nil         => ZIO.fail(new SQLException("Expected single result but got none"))
      case results     => ZIO.fail(new SQLException(s"Expected single result but got ${results.size}"))
    }

  /** Execute and return Option */
  def executeOption: ZIO[DbContext, SQLException, Option[T]] =
    execute.map(_.headOption)

  /** Execute aggregate query returning a single value */
  def executeAggregate[R](aggQuery: DSLContext => ResultQuery[Record], resultDecoder: Decoder[R]): ZIO[DbContext, SQLException, R] =
    ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val dsl = DSL.using(conn, ctx.dialect)
        val result = aggQuery(dsl).fetchOne()
        resultDecoder.decode(result, 0)
      }
    }

  /** Internal: Create new query with modified builder */
  private[jooq] def withBuilder[R](
    newBuilder: DSLContext => ResultQuery[Record],
    newDecoder: Decoder[R]
  ): JooqQuery[R] =
    new JooqQuery[R](newBuilder, newDecoder, dialect, tableName, whereCondition)

  /** Internal: Create new query with added where condition */
  private[jooq] def withCondition(
    newBuilder: DSLContext => ResultQuery[Record],
    condition: DSLContext => Condition
  ): JooqQuery[T] = {
    val combinedCondition: DSLContext => Condition = whereCondition match {
      case Some(existing) => dsl => existing(dsl).and(condition(dsl))
      case None => condition
    }
    new JooqQuery[T](newBuilder, decoder, dialect, tableName, Some(combinedCondition))
  }

  /** Internal: Access the underlying query builder */
  private[jooq] def getQueryBuilder: DSLContext => ResultQuery[Record] = queryBuilder

  /** Internal: Access the decoder */
  private[jooq] def getDecoder: Decoder[T] = decoder

  /** Internal: Access the dialect */
  private[jooq] def getDialect: SQLDialect = dialect

  /** Internal: Access the table name */
  private[jooq] def getTableName: String = tableName

  /** Internal: Access the where condition */
  private[jooq] def getWhereCondition: Option[DSLContext => Condition] = whereCondition
}

object JooqQuery {

  /** Create a new query wrapper */
  def apply[T](
    queryBuilder: DSLContext => ResultQuery[Record],
    decoder: Decoder[T],
    dialect: SQLDialect,
    tableName: String = "",
    whereCondition: Option[DSLContext => Condition] = None
  ): JooqQuery[T] = new JooqQuery(queryBuilder, decoder, dialect, tableName, whereCondition)
}
