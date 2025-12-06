package zio.jooq.wrapper

import org.jooq.{DSLContext, Query => JooqBaseQuery, Record, ResultQuery, SQLDialect, InsertReturningStep}
import org.jooq.impl.DSL
import zio.*
import javax.sql.DataSource
import java.sql.SQLException
import scala.jdk.CollectionConverters.*
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

/** Action Wrapper (Insert/Update/Delete) */
final class JooqAction[T](
  private[jooq] val actionBuilder: DSLContext => JooqBaseQuery,
  private[jooq] val dialect: SQLDialect,
  private[jooq] val tableName: String,
  private[jooq] val isNoOp: Boolean = false,
  // For insert actions, store the builder that returns InsertReturningStep for chaining .returning()
  private[jooq] val insertReturningBuilder: Option[DSLContext => InsertReturningStep[Record]] = None
) {

  def sql: String = {
    if (isNoOp) "-- no-op (empty batch)"
    else {
      val dsl = DSL.using(dialect)
      actionBuilder(dsl).getSQL
    }
  }

  def sqlWithParams: String = {
    if (isNoOp) "-- no-op (empty batch)"
    else {
      val dsl = DSL.using(dialect)
      actionBuilder(dsl).getSQL(org.jooq.conf.ParamType.INLINED)
    }
  }

  /** Execute action using DbContext - works in both normal and transactional mode */
  def execute: ZIO[DbContext, SQLException, Long] =
    if (isNoOp) ZIO.succeed(0L)
    else ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val dsl = DSL.using(conn, ctx.dialect)
        actionBuilder(dsl).execute().toLong
      }
    }

  /** Internal access */
  private[jooq] def getActionBuilder: DSLContext => JooqBaseQuery = actionBuilder
  private[jooq] def getDialect: SQLDialect = dialect
  private[jooq] def getTableName: String = tableName
  private[jooq] def getInsertReturningBuilder: Option[DSLContext => InsertReturningStep[Record]] = insertReturningBuilder
}

object JooqAction {
  def apply[T](
    actionBuilder: DSLContext => JooqBaseQuery,
    dialect: SQLDialect,
    tableName: String
  ): JooqAction[T] = new JooqAction[T](actionBuilder, dialect, tableName)

  /** Create an insert action with returning support */
  def insert[T](
    actionBuilder: DSLContext => JooqBaseQuery,
    insertReturningBuilder: DSLContext => InsertReturningStep[Record],
    dialect: SQLDialect,
    tableName: String
  ): JooqAction[T] = new JooqAction[T](actionBuilder, dialect, tableName, isNoOp = false, Some(insertReturningBuilder))

  /** Create a no-op action that returns 0 rows affected (for empty batch operations) */
  def noOp[T](dialect: SQLDialect, tableName: String): JooqAction[T] =
    new JooqAction[T](
      actionBuilder = _ => null,  // Will be handled specially in execute
      dialect = dialect,
      tableName = tableName,
      isNoOp = true
    )
}

/** Action Wrapper with returning value */
final class JooqActionReturning[T](
  private[jooq] val actionBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[T],
  private[jooq] val dialect: SQLDialect
) {

  def sql: String = {
    val dsl = DSL.using(dialect)
    actionBuilder(dsl).getSQL
  }

  def sqlWithParams: String = {
    val dsl = DSL.using(dialect)
    actionBuilder(dsl).getSQL(org.jooq.conf.ParamType.INLINED)
  }

  def execute: ZIO[DbContext, SQLException, T] =
    ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val dsl = DSL.using(conn, ctx.dialect)
        val record = actionBuilder(dsl).fetchOne()
        decoder.decode(record, 0)
      }
    }

  def executeOption: ZIO[DbContext, SQLException, Option[T]] =
    ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val dsl = DSL.using(conn, ctx.dialect)
        val record = actionBuilder(dsl).fetchOne()
        Option(record).map(r => decoder.decode(r, 0))
      }
    }
}

object JooqActionReturning {
  def apply[T](
    actionBuilder: DSLContext => ResultQuery[Record],
    decoder: Decoder[T],
    dialect: SQLDialect
  ): JooqActionReturning[T] = new JooqActionReturning(actionBuilder, decoder, dialect)
}
