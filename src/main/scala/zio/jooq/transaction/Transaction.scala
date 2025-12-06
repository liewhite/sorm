package zio.jooq.transaction

import zio.*
import javax.sql.DataSource
import java.sql.{Connection, SQLException, Savepoint}
import org.jooq.{DSLContext, SQLDialect}
import org.jooq.impl.DSL

/** Transaction context - carries the connection and dialect */
final class TransactionContext private[transaction] (
  private[jooq] val connection: Connection,
  private[jooq] val dialect: SQLDialect
) {
  /** Get jOOQ DSLContext for this transaction */
  def dsl: DSLContext = DSL.using(connection, dialect)

  /** Create a savepoint */
  def savepoint(name: String): ZIO[Any, SQLException, Savepoint] =
    ZIO.attemptBlocking {
      connection.setSavepoint(name)
    }.refineToOrDie[SQLException]

  /** Rollback to a savepoint */
  def rollbackTo(savepoint: Savepoint): ZIO[Any, SQLException, Unit] =
    ZIO.attemptBlocking {
      connection.rollback(savepoint)
    }.refineToOrDie[SQLException]

  /** Release a savepoint */
  def releaseSavepoint(savepoint: Savepoint): ZIO[Any, SQLException, Unit] =
    ZIO.attemptBlocking {
      connection.releaseSavepoint(savepoint)
    }.refineToOrDie[SQLException]
}

object Transaction {

  /** Run a block of code within a transaction
    *
    * Example:
    * {{{
    * Transaction.run(SQLDialect.H2) { ctx =>
    *   for {
    *     _ <- executeInTransaction(ctx, insertAction1)
    *     _ <- executeInTransaction(ctx, insertAction2)
    *   } yield ()
    * }
    * }}}
    */
  def run[A](dialect: SQLDialect)(block: TransactionContext => ZIO[Any, SQLException, A]): ZIO[DataSource, SQLException, A] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.acquireReleaseWith(
        acquire = ZIO.attemptBlocking {
          val conn = ds.getConnection()
          conn.setAutoCommit(false)
          new TransactionContext(conn, dialect)
        }.refineToOrDie[SQLException]
      )(
        release = ctx => ZIO.succeed {
          try ctx.connection.close()
          catch { case _: Exception => () }
        }
      )(
        use = ctx =>
          block(ctx)
            .tapBoth(
              _ => ZIO.attemptBlocking(ctx.connection.rollback()).ignore,
              _ => ZIO.attemptBlocking(ctx.connection.commit()).refineToOrDie[SQLException]
            )
      )
    }

  /** Run a block of code within a transaction, automatically detecting dialect from DataSource
    * Note: Uses H2 dialect as default. For production use, specify the dialect explicitly.
    */
  def runAuto[A](block: TransactionContext => ZIO[Any, SQLException, A]): ZIO[DataSource, SQLException, A] =
    run(SQLDialect.H2)(block)

  /** Execute a raw SQL query within a transaction */
  def execute(ctx: TransactionContext)(sql: String): ZIO[Any, SQLException, Int] =
    ZIO.attemptBlocking {
      ctx.dsl.execute(sql)
    }.refineToOrDie[SQLException]

  /** Execute a raw SQL query and return results within a transaction */
  def query[T](ctx: TransactionContext)(sql: String)(mapper: org.jooq.Record => T): ZIO[Any, SQLException, List[T]] =
    ZIO.attemptBlocking {
      import scala.jdk.CollectionConverters.*
      ctx.dsl.fetch(sql).asScala.toList.map(mapper)
    }.refineToOrDie[SQLException]

  /** Run with a savepoint - if the inner block fails, rollback to savepoint */
  def withSavepoint[A](ctx: TransactionContext, name: String)(block: ZIO[Any, SQLException, A]): ZIO[Any, SQLException, A] =
    for {
      sp <- ctx.savepoint(name)
      result <- block.tapError(_ => ctx.rollbackTo(sp))
      _ <- ctx.releaseSavepoint(sp).ignore  // Release savepoint on success
    } yield result
}

/** Extension methods for executing actions/queries within a transaction */
extension [T](action: zio.jooq.wrapper.JooqAction[T]) {
  /** Execute action within a transaction context */
  def executeIn(ctx: TransactionContext): ZIO[Any, SQLException, Long] =
    ZIO.attemptBlocking {
      if (action.isNoOp) 0L
      else action.getActionBuilder(ctx.dsl).execute().toLong
    }.refineToOrDie[SQLException]
}

extension [T](query: zio.jooq.wrapper.JooqQuery[T]) {
  /** Execute query within a transaction context */
  def executeIn(ctx: TransactionContext): ZIO[Any, SQLException, List[T]] =
    ZIO.attemptBlocking {
      import scala.jdk.CollectionConverters.*
      val result = query.getQueryBuilder(ctx.dsl).fetch()
      result.asScala.toList.zipWithIndex.map { case (r, _) =>
        query.getDecoder.decode(r, 0)
      }
    }.refineToOrDie[SQLException]
}
