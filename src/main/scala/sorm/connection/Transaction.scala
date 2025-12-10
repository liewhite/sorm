package sorm.connection

import sorm.dialect.{Dialect, DialectType}
import zio.*
import java.sql.{Connection, SQLException, Savepoint}
import javax.sql.DataSource

/** 事务管理器 */
object Transaction {

  /** 在事务中执行操作 (类型擦除)
    *
    * - 成功: 提交事务
    * - 失败: 回滚事务
    */
  def run[R, E >: SQLException, A](
    ds: DataSource,
    dialect: Dialect
  )(
    body: ZIO[DbContext[DialectType] & R, E, A]
  ): ZIO[R, E, A] =
    ZIO.acquireReleaseWith(
      acquire = ZIO.attemptBlocking {
        val conn = ds.getConnection()
        conn.setAutoCommit(false)
        conn
      }.refineToOrDie[SQLException]
    )(
      release = conn => ZIO.succeed {
        try {
          conn.setAutoCommit(true)
          conn.close()
        } catch {
          case _: Exception => ()
        }
      }
    ) { conn =>
      val txContext: DbContext[DialectType] = DbContext.transactional(conn, dialect)

      body.provideSomeLayer[R](ZLayer.succeed(txContext))
        .tapBoth(
          // 失败时回滚
          _ => ZIO.attemptBlocking(conn.rollback()).ignore,
          // 成功时提交
          _ => ZIO.attemptBlocking(conn.commit()).refineToOrDie[SQLException]
        )
    }

  /** 在事务中执行操作 (类型安全)
    *
    * 保留方言类型信息，用于编译时检查。
    */
  def runTyped[D <: DialectType : Tag, R, E >: SQLException, A](
    ds: DataSource,
    dialect: Dialect
  )(
    body: ZIO[DbContext[D] & R, E, A]
  ): ZIO[R, E, A] =
    ZIO.acquireReleaseWith(
      acquire = ZIO.attemptBlocking {
        val conn = ds.getConnection()
        conn.setAutoCommit(false)
        conn
      }.refineToOrDie[SQLException]
    )(
      release = conn => ZIO.succeed {
        try {
          conn.setAutoCommit(true)
          conn.close()
        } catch {
          case _: Exception => ()
        }
      }
    ) { conn =>
      val txContext: DbContext[D] = DbContext.transactional[D](conn, dialect)

      body.provideSomeLayer[R](ZLayer.succeed(txContext))
        .tapBoth(
          // 失败时回滚
          _ => ZIO.attemptBlocking(conn.rollback()).ignore,
          // 成功时提交
          _ => ZIO.attemptBlocking(conn.commit()).refineToOrDie[SQLException]
        )
    }

  /** 创建 savepoint 并在失败时回滚到该点
    *
    * 必须在事务内调用
    */
  def withSavepoint[D <: DialectType : Tag, R, E >: SQLException, A](
    name: String
  )(
    body: ZIO[DbContext[D] & R, E, A]
  ): ZIO[DbContext[D] & R, E, A] =
    ZIO.serviceWithZIO[DbContext[D]] { ctx =>
      ctx.withConnection { conn =>
        val savepoint = conn.setSavepoint(name)
        savepoint
      }.flatMap { savepoint =>
        body.tapError { _ =>
          ctx.withConnection { conn =>
            conn.rollback(savepoint)
          }
        }
      }
    }
}
