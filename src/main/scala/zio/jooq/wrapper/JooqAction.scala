package zio.jooq.wrapper

import org.jooq.{DSLContext, Query => JooqBaseQuery, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import javax.sql.DataSource
import java.sql.SQLException
import scala.jdk.CollectionConverters.*
import zio.jooq.codec.Decoder

/** Action Wrapper (Insert/Update/Delete) */
final class JooqAction[T](
  private[jooq] val actionBuilder: DSLContext => JooqBaseQuery,
  private[jooq] val dialect: SQLDialect,
  private[jooq] val tableName: String,
  private[jooq] val isNoOp: Boolean = false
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

  /** Execute action, return affected row count */
  def execute: ZIO[DataSource, SQLException, Long] =
    if (isNoOp) ZIO.succeed(0L)
    else ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          val dsl = DSL.using(conn, dialect)
          actionBuilder(dsl).execute().toLong
        } finally {
          conn.close()
        }
      }.refineToOrDie[SQLException]
    }

  /** Internal access */
  private[jooq] def getActionBuilder: DSLContext => JooqBaseQuery = actionBuilder
  private[jooq] def getDialect: SQLDialect = dialect
  private[jooq] def getTableName: String = tableName
}

object JooqAction {
  def apply[T](
    actionBuilder: DSLContext => JooqBaseQuery,
    dialect: SQLDialect,
    tableName: String
  ): JooqAction[T] = new JooqAction[T](actionBuilder, dialect, tableName)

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

  def execute: ZIO[DataSource, SQLException, T] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          val dsl = DSL.using(conn, dialect)
          val record = actionBuilder(dsl).fetchOne()
          decoder.decode(record, 0)
        } finally {
          conn.close()
        }
      }.refineToOrDie[SQLException]
    }

  def executeOption: ZIO[DataSource, SQLException, Option[T]] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          val dsl = DSL.using(conn, dialect)
          val record = actionBuilder(dsl).fetchOne()
          Option(record).map(r => decoder.decode(r, 0))
        } finally {
          conn.close()
        }
      }.refineToOrDie[SQLException]
    }
}

object JooqActionReturning {
  def apply[T](
    actionBuilder: DSLContext => ResultQuery[Record],
    decoder: Decoder[T],
    dialect: SQLDialect
  ): JooqActionReturning[T] = new JooqActionReturning(actionBuilder, decoder, dialect)
}
