package zio.jooq.dsl

import org.jooq.SQLDialect
import zio.*
import javax.sql.DataSource
import java.sql.SQLException
import zio.jooq.wrapper.JooqQuery
import zio.jooq.`macro`.QueryMacro
import zio.jooq.context.DbContext
import zio.jooq.transaction.Transaction

/** Query Builder - carries dialect configuration, serves as query entry point */
class Query(val dialect: SQLDialect) {

  /** Query entry point - expands to JooqQuery[T] at compile time */
  inline def apply[T <: Product]: JooqQuery[T] = ${ QueryMacro.queryImpl[T]('this) }

  /** Run a block within a transaction using this Query's dialect
    *
    * Example:
    * {{{
    * val query = Query.h2
    * query.transaction {
    *   for {
    *     _ <- query[User].insert(user1).execute
    *     _ <- query[User].insert(user2).execute
    *   } yield ()
    * }
    * }}}
    */
  def transaction[R, A](block: ZIO[R & DbContext, SQLException, A]): ZIO[R & DataSource, SQLException, A] =
    Transaction.run(dialect)(block)

  /** Run with savepoint support within a transaction */
  def withSavepoint[R, A](name: String)(block: ZIO[R & DbContext, SQLException, A]): ZIO[R & DbContext, SQLException, A] =
    Transaction.withSavepoint(name)(block)

  /** Create DbContext layer for this dialect */
  def dbContextLayer: ZLayer[DataSource, Nothing, DbContext] =
    DbContext.layer(dialect)
}

object Query {

  def apply(dialect: SQLDialect): Query = new Query(dialect)

  // Predefined common dialects
  val postgres: Query = Query(SQLDialect.POSTGRES)
  val mysql: Query = Query(SQLDialect.MYSQL)
  val h2: Query = Query(SQLDialect.H2)
  val sqlite: Query = Query(SQLDialect.SQLITE)
  val default: Query = Query(SQLDialect.DEFAULT)
}
