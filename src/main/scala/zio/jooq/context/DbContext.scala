package zio.jooq.context

import zio.*
import javax.sql.DataSource
import java.sql.{Connection, SQLException}
import org.jooq.{DSLContext, SQLDialect}
import org.jooq.impl.DSL

/** Abstract database context - unified interface for normal and transactional access */
trait DbContext {
  def dialect: SQLDialect

  /** Execute a database operation with a connection */
  def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A]

  /** Get a jOOQ DSLContext for this connection */
  def withDsl[A](f: DSLContext => A): ZIO[Any, SQLException, A] =
    withConnection(conn => f(DSL.using(conn, dialect)))
}

object DbContext {

  /** Create DbContext from DataSource - each operation gets a new connection */
  def fromDataSource(ds: DataSource, sqlDialect: SQLDialect): DbContext =
    new DbContext {
      val dialect: SQLDialect = sqlDialect

      def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A] =
        ZIO.acquireReleaseWith(
          acquire = ZIO.attemptBlocking(ds.getConnection()).refineToOrDie[SQLException]
        )(
          release = conn => ZIO.succeed(try conn.close() catch { case _: Exception => () })
        )(
          use = conn => ZIO.attemptBlocking(f(conn)).refineToOrDie[SQLException]
        )
    }

  /** Create DbContext for a transaction - reuses the same connection */
  private[jooq] def transactional(conn: Connection, sqlDialect: SQLDialect): DbContext =
    new DbContext {
      val dialect: SQLDialect = sqlDialect

      def withConnection[A](f: Connection => A): ZIO[Any, SQLException, A] =
        ZIO.attemptBlocking(f(conn)).refineToOrDie[SQLException]
    }

  /** Layer from DataSource and dialect */
  def layer(dialect: SQLDialect): ZLayer[DataSource, Nothing, DbContext] =
    ZLayer.fromFunction((ds: DataSource) => fromDataSource(ds, dialect))

  /** Convenient layers for common databases */
  val h2: ZLayer[DataSource, Nothing, DbContext] = layer(SQLDialect.H2)
  val postgres: ZLayer[DataSource, Nothing, DbContext] = layer(SQLDialect.POSTGRES)
  val mysql: ZLayer[DataSource, Nothing, DbContext] = layer(SQLDialect.MYSQL)
}
