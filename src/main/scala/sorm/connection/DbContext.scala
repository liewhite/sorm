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
  *           默认为 DialectType (顶层类型)，用于向后兼容
  *
  * 类型安全示例:
  * {{{
  * // 明确指定方言类型，获得编译时检查
  * given ctx: DbContext[DialectType.MySQL] = DbContext.forMySQL(dataSource)
  *
  * // 类型擦除模式，保持向后兼容
  * given ctx: DbContext[DialectType] = DbContext.fromDataSource(dataSource, MySQLDialect)
  * }}}
  */
trait DbContext[+D <: DialectType] {
  /** 当前使用的方言 */
  def dialect: Dialect

  /** 在连接上执行操作 */
  def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A]
}

object DbContext {

  // ========== 类型安全构造器 (推荐) ==========

  /** 创建 MySQL 方言的 DbContext (类型安全)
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

  // ========== 便捷构造器 (向后兼容) ==========

  /** 从 DataSource 创建 DbContext (类型擦除，向后兼容)
    *
    * 每次 withConnection 调用都会从连接池获取新连接，
    * 操作完成后自动归还连接。
    *
    * ⚠️ 此方法返回类型擦除的DbContext，方言特定API的检查会推迟到运行时。
    *    推荐使用类型安全的构造器 (forMySQL, forPostgreSQL, etc.)
    */
  def fromDataSource(ds: DataSource, d: Dialect): DbContext[DialectType] =
    new DbContext[DialectType] {
      val dialect: Dialect = d

      def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A] =
        ZIO.acquireReleaseWith(
          acquire = ZIO.attemptBlocking(ds.getConnection()).refineToOrDie[SQLException]
        )(
          release = conn => ZIO.succeed(try conn.close() catch { case _: Exception => () })
        )(
          use = conn => ZIO.attemptBlocking(f(conn)).refineToOrDie[SQLException]
        )
    }

  /** 根据方言对象动态创建DbContext (类型擦除)
    *
    * 此方法用于从配置文件动态加载方言的场景。
    */
  def fromDialect(ds: DataSource, dialect: Dialect): DbContext[DialectType] =
    dialect match {
      case MySQLDialect => forMySQL(ds)
      case PostgresDialect => forPostgreSQL(ds)
      case H2Dialect => forH2(ds)
      case SQLiteDialect => forSQLite(ds)
      case _ => fromDataSource(ds, dialect)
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

  /** 创建 DbContext Layer (类型擦除) */
  def layer(dialect: Dialect): ZLayer[DataSource, Nothing, DbContext[DialectType]] =
    ZLayer.fromFunction((ds: DataSource) => fromDataSource(ds, dialect))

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
