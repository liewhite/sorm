package zio.jooq.dsl

import org.jooq.SQLDialect
import zio.*
import javax.sql.DataSource
import java.sql.SQLException
import zio.jooq.wrapper.JooqQuery
import zio.jooq.`macro`.QueryMacro
import zio.jooq.context.DbContext
import zio.jooq.transaction.Transaction
import zio.jooq.schema.{Migrator, MigrationResult, MigratorMacro, TableDef, SchemaDiff}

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

  // ========== Schema Migration Methods ==========

  /** Internal migrator instance */
  private lazy val migrator: Migrator = new Migrator(dialect)

  /** Migrate a table based on case class definition
    *
    * Example:
    * {{{
    * val query = Query.h2
    * query.migrate[User]  // Creates or updates USERS table
    * }}}
    */
  inline def migrate[T <: Product]: ZIO[DataSource, SQLException, MigrationResult] =
    ${ MigratorMacro.migrateImpl[T]('migrator) }

  /** Preview migration DDL without executing
    *
    * Example:
    * {{{
    * val ddls = query.preview[User]
    * ddls.foreach(println)
    * }}}
    */
  inline def preview[T <: Product]: List[String] =
    ${ MigratorMacro.previewImpl[T]('migrator) }

  /** Generate CREATE TABLE DDL for a case class
    *
    * Example:
    * {{{
    * val ddl = query.createTableDDL[User]
    * println(ddl)
    * }}}
    */
  inline def createTableDDL[T <: Product]: String =
    ${ MigratorMacro.createTableDDLImpl[T]('migrator) }

  /** Read current table schema from database */
  def readTableSchema(tableName: String): ZIO[DataSource, SQLException, Option[TableDef]] =
    migrator.readTableSchema(tableName)

  /** Execute DDL statements */
  def executeDDL(ddls: List[String]): ZIO[DataSource, SQLException, Unit] =
    migrator.executeDDL(ddls)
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
