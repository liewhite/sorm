package zio.jooq.action

import org.jooq.{DSLContext, Query => JooqBaseQuery, Record, ResultQuery, SQLDialect, InsertReturningStep}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

/** InsertAction - represents an INSERT operation
  *
  * Can be executed directly or chained with .returningGenerated()
  */
final class InsertAction[T](
  private[jooq] val actionBuilder: DSLContext => JooqBaseQuery,
  private[jooq] val insertReturningBuilder: Option[DSLContext => InsertReturningStep[Record]],
  private[jooq] val dialect: SQLDialect,
  private[jooq] val tableName: String,
  private[jooq] val isNoOp: Boolean = false
) {

  /** Get SQL string */
  def sql: String = {
    if (isNoOp) "-- no-op (empty batch)"
    else {
      val dsl = DSL.using(dialect)
      actionBuilder(dsl).getSQL
    }
  }

  /** Get SQL with inlined parameters */
  def sqlWithParams: String = {
    if (isNoOp) "-- no-op (empty batch)"
    else {
      val dsl = DSL.using(dialect)
      actionBuilder(dsl).getSQL(org.jooq.conf.ParamType.INLINED)
    }
  }

  /** Execute insert and return affected row count */
  def execute: ZIO[DbContext, SQLException, Long] =
    if (isNoOp) ZIO.succeed(0L)
    else ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val dsl = DSL.using(conn, ctx.dialect)
        actionBuilder(dsl).execute().toLong
      }
    }

  // returningGenerated is implemented via macro extension

  // ========== Internal Accessors ==========

  private[jooq] def getActionBuilder: DSLContext => JooqBaseQuery = actionBuilder
  private[jooq] def getInsertReturningBuilder: Option[DSLContext => InsertReturningStep[Record]] = insertReturningBuilder
  private[jooq] def getDialect: SQLDialect = dialect
  private[jooq] def getTableName: String = tableName
}

object InsertAction {
  def apply[T](
    actionBuilder: DSLContext => JooqBaseQuery,
    dialect: SQLDialect,
    tableName: String
  ): InsertAction[T] = new InsertAction[T](actionBuilder, None, dialect, tableName)

  def withReturning[T](
    actionBuilder: DSLContext => JooqBaseQuery,
    insertReturningBuilder: DSLContext => InsertReturningStep[Record],
    dialect: SQLDialect,
    tableName: String
  ): InsertAction[T] = new InsertAction[T](actionBuilder, Some(insertReturningBuilder), dialect, tableName)

  def noOp[T](dialect: SQLDialect, tableName: String): InsertAction[T] =
    new InsertAction[T](_ => null, None, dialect, tableName, isNoOp = true)
}
