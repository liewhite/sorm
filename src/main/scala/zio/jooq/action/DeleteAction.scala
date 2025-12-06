package zio.jooq.action

import org.jooq.{DSLContext, Query => JooqBaseQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import zio.jooq.context.DbContext

/** DeleteAction - represents a DELETE operation */
final class DeleteAction[T](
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

  /** Execute delete and return affected row count */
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

object DeleteAction {
  def apply[T](
    actionBuilder: DSLContext => JooqBaseQuery,
    dialect: SQLDialect,
    tableName: String
  ): DeleteAction[T] = new DeleteAction[T](actionBuilder, dialect, tableName)
}
