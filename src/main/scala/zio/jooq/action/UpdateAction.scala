package zio.jooq.action

import org.jooq.{DSLContext, Query => JooqBaseQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import zio.jooq.context.DbContext

/** UpdateAction - represents an UPDATE operation */
final class UpdateAction[T](
  private[jooq] val actionBuilder: DSLContext => JooqBaseQuery,
  private[jooq] val dialect: SQLDialect,
  private[jooq] val tableName: String
) {

  /** Get SQL string */
  def sql: String = {
    val dsl = DSL.using(dialect)
    actionBuilder(dsl).getSQL
  }

  /** Get SQL with inlined parameters */
  def sqlWithParams: String = {
    val dsl = DSL.using(dialect)
    actionBuilder(dsl).getSQL(org.jooq.conf.ParamType.INLINED)
  }

  /** Execute update and return affected row count */
  def execute: ZIO[DbContext, SQLException, Long] =
    ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val dsl = DSL.using(conn, ctx.dialect)
        actionBuilder(dsl).execute().toLong
      }
    }

  // ========== Internal Accessors ==========

  private[jooq] def getActionBuilder: DSLContext => JooqBaseQuery = actionBuilder
  private[jooq] def getDialect: SQLDialect = dialect
  private[jooq] def getTableName: String = tableName
}

object UpdateAction {
  def apply[T](
    actionBuilder: DSLContext => JooqBaseQuery,
    dialect: SQLDialect,
    tableName: String
  ): UpdateAction[T] = new UpdateAction[T](actionBuilder, dialect, tableName)
}
