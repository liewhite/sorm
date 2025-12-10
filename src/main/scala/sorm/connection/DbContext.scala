package sorm.connection

import sorm.dialect.{Dialect, DialectType, H2Dialect, MySQLDialect, PostgresDialect, SQLiteDialect}
import zio.*
import java.sql.{Connection, SQLException}
import javax.sql.DataSource

/** 数据库上下文 - 提供连接和方言信息
  *
  * 这是执行数据库操作的核心抽象，支持:
  * - 普通操作: 每次操作获取新连接
  * - 事务操作: 复用同一连接
  *
  * @tparam D 方言类型标记，用于编译时类型安全检查
  *
  * 类型安全示例:
  * {{{
  * // 明确指定方言类型，获得编译时检查
  * given ctx: DbContext[DialectType.MySQL] = DbContext.forMySQL(dataSource)
  * given ctx: DbContext[DialectType.PostgreSQL] = DbContext.forPostgreSQL(dataSource)
  * }}}
  */
trait DbContext[+D <: DialectType] {
  /** 当前使用的方言 */
  def dialect: Dialect

  /** 在连接上执行操作 */
  def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A]
}

object DbContext {

  // ========== 类型安全构造器 ==========

  /** 创建 MySQL 方言的 DbContext
    *
    * 使用此构造器可获得编译时类型检查，只有MySQL支持的API才可用。
    */
  def forMySQL(ds: DataSource): DbContext[DialectType.MySQL] =
    new DbContext[DialectType.MySQL] {
      val dialect: Dialect = MySQLDialect

      def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A] =
        ZIO.acquireReleaseWith(
          acquire = ZIO.attemptBlocking(ds.getConnection()).refineToOrDie[SQLException]
        )(
          release = conn => ZIO.succeed(try conn.close() catch { case _: Exception => () })
        )(
          use = conn => ZIO.attemptBlocking(f(conn)).refineToOrDie[SQLException]
        )
    }

  /** 创建 PostgreSQL 方言的 DbContext (类型安全) */
  def forPostgreSQL(ds: DataSource): DbContext[DialectType.PostgreSQL] =
    new DbContext[DialectType.PostgreSQL] {
      val dialect: Dialect = PostgresDialect

      def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A] =
        ZIO.acquireReleaseWith(
          acquire = ZIO.attemptBlocking(ds.getConnection()).refineToOrDie[SQLException]
        )(
          release = conn => ZIO.succeed(try conn.close() catch { case _: Exception => () })
        )(
          use = conn => ZIO.attemptBlocking(f(conn)).refineToOrDie[SQLException]
        )
    }

  /** 创建 H2 方言的 DbContext (类型安全) */
  def forH2(ds: DataSource): DbContext[DialectType.H2] =
    new DbContext[DialectType.H2] {
      val dialect: Dialect = H2Dialect

      def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A] =
        ZIO.acquireReleaseWith(
          acquire = ZIO.attemptBlocking(ds.getConnection()).refineToOrDie[SQLException]
        )(
          release = conn => ZIO.succeed(try conn.close() catch { case _: Exception => () })
        )(
          use = conn => ZIO.attemptBlocking(f(conn)).refineToOrDie[SQLException]
        )
    }

  /** 创建 SQLite 方言的 DbContext (类型安全) */
  def forSQLite(ds: DataSource): DbContext[DialectType.SQLite] =
    new DbContext[DialectType.SQLite] {
      val dialect: Dialect = SQLiteDialect

      def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A] =
        ZIO.acquireReleaseWith(
          acquire = ZIO.attemptBlocking(ds.getConnection()).refineToOrDie[SQLException]
        )(
          release = conn => ZIO.succeed(try conn.close() catch { case _: Exception => () })
        )(
          use = conn => ZIO.attemptBlocking(f(conn)).refineToOrDie[SQLException]
        )
    }

  // ========== 事务支持 ==========

  /** 事务专用 DbContext (包内可见)
    *
    * 复用同一连接，不关闭连接（由事务管理器负责）
    */
  private[connection] def transactional[D <: DialectType](
    conn: Connection,
    d: Dialect
  ): DbContext[D] =
    new DbContext[D] {
      val dialect: Dialect = d

      def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A] =
        ZIO.attemptBlocking(f(conn)).refineToOrDie[SQLException]
    }

  // ========== ZLayer 支持 ==========

  /** 创建类型安全的 MySQL DbContext Layer */
  def layerMySQL: ZLayer[DataSource, Nothing, DbContext[DialectType.MySQL]] =
    ZLayer.fromFunction((ds: DataSource) => forMySQL(ds))

  /** 创建类型安全的 PostgreSQL DbContext Layer */
  def layerPostgreSQL: ZLayer[DataSource, Nothing, DbContext[DialectType.PostgreSQL]] =
    ZLayer.fromFunction((ds: DataSource) => forPostgreSQL(ds))

  /** 创建类型安全的 H2 DbContext Layer */
  def layerH2: ZLayer[DataSource, Nothing, DbContext[DialectType.H2]] =
    ZLayer.fromFunction((ds: DataSource) => forH2(ds))

  /** 创建类型安全的 SQLite DbContext Layer */
  def layerSQLite: ZLayer[DataSource, Nothing, DbContext[DialectType.SQLite]] =
    ZLayer.fromFunction((ds: DataSource) => forSQLite(ds))
}
