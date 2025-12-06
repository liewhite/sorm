package zio.jooq.query

import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import scala.jdk.CollectionConverters.*
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

/** Executable trait - base for all query types that can return results */
trait Executable[T] {

  /** Get SQL string */
  def sql: String

  /** Get SQL with inlined parameters (for debugging) */
  def sqlWithParams: String

  /** Execute query and return all results */
  def execute: ZIO[DbContext, SQLException, List[T]]

  /** Execute query and return single result (fail if not exactly one) */
  def executeSingle: ZIO[DbContext, SQLException, T] =
    execute.flatMap {
      case head :: Nil => ZIO.succeed(head)
      case Nil         => ZIO.fail(new SQLException("Expected single result but got none"))
      case results     => ZIO.fail(new SQLException(s"Expected single result but got ${results.size}"))
    }

  /** Execute query and return Option */
  def executeOption: ZIO[DbContext, SQLException, Option[T]] =
    execute.map(_.headOption)
}

/** Internal helper for executing queries */
private[query] object QueryExecutor {

  def executeQuery[T](
    queryBuilder: DSLContext => ResultQuery[Record],
    decoder: Decoder[T]
  ): ZIO[DbContext, SQLException, List[T]] =
    ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val dsl = DSL.using(conn, ctx.dialect)
        val result = queryBuilder(dsl).fetch()
        result.asScala.toList.map { r =>
          decoder.decode(r, 0)
        }
      }
    }

  def getSQL(queryBuilder: DSLContext => ResultQuery[Record], dialect: SQLDialect): String = {
    val dsl = DSL.using(dialect)
    queryBuilder(dsl).getSQL
  }

  def getSQLWithParams(queryBuilder: DSLContext => ResultQuery[Record], dialect: SQLDialect): String = {
    val dsl = DSL.using(dialect)
    queryBuilder(dsl).getSQL(org.jooq.conf.ParamType.INLINED)
  }
}
