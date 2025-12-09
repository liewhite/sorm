package sorm.connection

import sorm.dialect.Dialect
import zio.*
import java.sql.{Connection, SQLException}
import javax.sql.DataSource

/** 数据库上下文 - 提供连接和方言信息
  *
  * 这是执行数据库操作的核心抽象，支持:
  * - 普通操作: 每次操作获取新连接
  * - 事务操作: 复用同一连接
  */
trait DbContext {
  /** 当前使用的方言 */
  def dialect: Dialect

  /** 在连接上执行操作 */
  def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A]
}

object DbContext {

  /** 从 DataSource 创建 DbContext
    *
    * 每次 withConnection 调用都会从连接池获取新连接，
    * 操作完成后自动归还连接。
    */
  def fromDataSource(ds: DataSource, d: Dialect): DbContext =
    new DbContext {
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

  /** 事务专用 DbContext (包内可见)
    *
    * 复用同一连接，不关闭连接（由事务管理器负责）
    */
  private[connection] def transactional(conn: Connection, d: Dialect): DbContext =
    new DbContext {
      val dialect: Dialect = d

      def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A] =
        ZIO.attemptBlocking(f(conn)).refineToOrDie[SQLException]
    }

  /** 创建 DbContext Layer */
  def layer(dialect: Dialect): ZLayer[DataSource, Nothing, DbContext] =
    ZLayer.fromFunction((ds: DataSource) => fromDataSource(ds, dialect))
}
