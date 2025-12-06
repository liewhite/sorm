package zio.jooq.transaction

import zio.*
import javax.sql.DataSource
import java.sql.{Connection, SQLException, Savepoint}
import org.jooq.{DSLContext, SQLDialect}
import org.jooq.impl.DSL
import zio.jooq.context.DbContext

object Transaction {

  /** Run a block of code within a transaction
    *
    * The block receives a DbContext that reuses the same connection.
    * All operations using `execute` within the block will use the transactional connection.
    *
    * Example:
    * {{{
    * Transaction.run(SQLDialect.H2) {
    *   for {
    *     _ <- query[User].insert(user1).execute
    *     _ <- query[User].insert(user2).execute
    *   } yield ()
    * }
    * }}}
    */
  def run[R, A](dialect: SQLDialect)(block: ZIO[R & DbContext, SQLException, A]): ZIO[R & DataSource, SQLException, A] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.acquireReleaseWith(
        acquire = ZIO.attemptBlocking {
          val conn = ds.getConnection()
          conn.setAutoCommit(false)
          conn
        }.refineToOrDie[SQLException]
      )(
        release = conn => ZIO.succeed {
          try conn.close()
          catch { case _: Exception => () }
        }
      )(
        use = conn => {
          val txContext = DbContext.transactional(conn, dialect)
          block
            .provideSomeLayer[R](ZLayer.succeed(txContext))
            .tapBoth(
              _ => ZIO.attemptBlocking(conn.rollback()).ignore,
              _ => ZIO.attemptBlocking(conn.commit()).refineToOrDie[SQLException]
            )
        }
      )
    }

  /** Run with H2 dialect */
  def h2[R, A](block: ZIO[R & DbContext, SQLException, A]): ZIO[R & DataSource, SQLException, A] =
    run(SQLDialect.H2)(block)

  /** Run with PostgreSQL dialect */
  def postgres[R, A](block: ZIO[R & DbContext, SQLException, A]): ZIO[R & DataSource, SQLException, A] =
    run(SQLDialect.POSTGRES)(block)

  /** Run with MySQL dialect */
  def mysql[R, A](block: ZIO[R & DbContext, SQLException, A]): ZIO[R & DataSource, SQLException, A] =
    run(SQLDialect.MYSQL)(block)

  /** Create a savepoint within a transaction */
  def savepoint(name: String): ZIO[DbContext, SQLException, Savepoint] =
    ZIO.serviceWithZIO[DbContext](_.withConnection(_.setSavepoint(name)))

  /** Rollback to a savepoint */
  def rollbackTo(sp: Savepoint): ZIO[DbContext, SQLException, Unit] =
    ZIO.serviceWithZIO[DbContext](_.withConnection(_.rollback(sp)))

  /** Release a savepoint */
  def releaseSavepoint(sp: Savepoint): ZIO[DbContext, SQLException, Unit] =
    ZIO.serviceWithZIO[DbContext](_.withConnection(_.releaseSavepoint(sp)))

  /** Run a block with savepoint - rollback to savepoint on failure */
  def withSavepoint[R, A](name: String)(block: ZIO[R & DbContext, SQLException, A]): ZIO[R & DbContext, SQLException, A] =
    for {
      sp <- savepoint(name)
      result <- block.tapError(_ => rollbackTo(sp))
      _ <- releaseSavepoint(sp).ignore
    } yield result
}
