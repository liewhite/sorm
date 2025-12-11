package sorm.connection

import sorm.dialect.{Dialect, H2Dialect, MySQLDialect, PostgresDialect, SQLiteDialect}
import zio.*
import java.sql.{Connection, SQLException}
import javax.sql.DataSource

/** 数据库上下文 - 提供连接和方言信息
  *
  * 这是执行数据库操作的核心抽象，支持:
  * - 普通操作: 每次操作获取新连接
  * - 事务操作: 复用同一连接
  *
  * @tparam D 方言类型，用于编译时类型安全检查（协变）
  *
  * 类型安全示例:
  * {{{
  * // 类型自动从 dialect 推导
  * val ctx = DbContext(dataSource, H2Dialect)       // DbContext[H2Dialect.type]
  * val ctx = DbContext(dataSource, MySQLDialect)    // DbContext[MySQLDialect.type]
  * }}}
  *
  * 协变设计使得 DbContext[H2Dialect.type] <: DbContext[Dialect]，
  * 这样 QueryExecutor 可以使用 DbContext[Dialect] 作为统一的服务类型。
  */
trait DbContext[+D <: Dialect] {
  /** 当前使用的方言 */
  def dialect: D

  /** 在连接上执行操作 */
  def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A]
}

object DbContext {

  /** 通用构造器 - 从 dialect 自动推导类型 D */
  def apply[D <: Dialect](ds: DataSource, d: D): DbContext[D] =
    new DbContext[D] {
      val dialect: D = d

      def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A] =
        ZIO.acquireReleaseWith(
          acquire = ZIO.attemptBlocking(ds.getConnection()).refineToOrDie[SQLException]
        )(
          release = conn => ZIO.succeed(try conn.close() catch { case _: Exception => () })
        )(
          use = conn => ZIO.attemptBlocking(f(conn)).refineToOrDie[SQLException]
        )
    }

  // ========== 便捷构造器 ==========

  /** 创建 MySQL 方言的 DbContext */
  def forMySQL(ds: DataSource): DbContext[MySQLDialect.type] = apply(ds, MySQLDialect)

  /** 创建 PostgreSQL 方言的 DbContext */
  def forPostgreSQL(ds: DataSource): DbContext[PostgresDialect.type] = apply(ds, PostgresDialect)

  /** 创建 H2 方言的 DbContext */
  def forH2(ds: DataSource): DbContext[H2Dialect.type] = apply(ds, H2Dialect)

  /** 创建 SQLite 方言的 DbContext */
  def forSQLite(ds: DataSource): DbContext[SQLiteDialect.type] = apply(ds, SQLiteDialect)

  // ========== 事务支持 ==========

  /** 事务专用 DbContext (包内可见)
    *
    * 复用同一连接，不关闭连接（由事务管理器负责）
    */
  private[connection] def transactional[D <: Dialect](
    conn: Connection,
    d: D
  ): DbContext[D] =
    new DbContext[D] {
      val dialect: D = d

      def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A] =
        ZIO.attemptBlocking(f(conn)).refineToOrDie[SQLException]
    }

  // ========== ZLayer 支持 ==========

  /** 通用 Layer 构造器 */
  def layer[D <: Dialect : zio.Tag](dialect: D): ZLayer[DataSource, Nothing, DbContext[D]] =
    ZLayer.fromFunction((ds: DataSource) => apply(ds, dialect))

  /** 创建类型安全的 MySQL DbContext Layer */
  def layerMySQL: ZLayer[DataSource, Nothing, DbContext[MySQLDialect.type]] =
    layer(MySQLDialect)

  /** 创建类型安全的 PostgreSQL DbContext Layer */
  def layerPostgreSQL: ZLayer[DataSource, Nothing, DbContext[PostgresDialect.type]] =
    layer(PostgresDialect)

  /** 创建类型安全的 H2 DbContext Layer */
  def layerH2: ZLayer[DataSource, Nothing, DbContext[H2Dialect.type]] =
    layer(H2Dialect)

  /** 创建类型安全的 SQLite DbContext Layer */
  def layerSQLite: ZLayer[DataSource, Nothing, DbContext[SQLiteDialect.type]] =
    layer(SQLiteDialect)
}
