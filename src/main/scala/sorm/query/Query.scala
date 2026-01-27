package sorm.query

import sorm.ast.SqlParam
import sorm.dialect.{Dialect, H2Dialect}
import sorm.query.dsl.{TableQuery, RawQuery}
import sorm.codec.Decoder
import sorm.`macro`.QueryStepMacro
import sorm.connection.{DbContext, Transaction}
import sorm.schema.{MigrationResult, SchemaMacro, SchemaOps, TableDef}
import zio.*
import javax.sql.DataSource
import java.sql.SQLException

/** Query Builder - carries dialect configuration, serves as query entry point
  *
  * @tparam D Dialect type parameter for compile-time type safety
  *
  * 使用示例:
  * {{{
  * val query = Query(H2Dialect)  // Query[H2Dialect.type] - 类型自动推导
  * query[User].filter(_.age > 18).execute
  * }}}
  */
class Query[D <: Dialect](val dialect: D) {

  /** Query entry point - expands to TableQuery[T, D] at compile time */
  inline def apply[T <: Product]: TableQuery[T, D] = ${ QueryStepMacro.queryImpl[T, D]('{ dialect }) }

  /** Raw SQL query with type-safe result decoding
    *
    * Example:
    * {{{
    * query.raw[User]("SELECT * FROM users WHERE age > ?", List(SqlParam.IntP(18))).execute
    * query.raw[(String, Int)]("SELECT name, age FROM users").execute
    * }}}
    */
  def raw[T: Decoder](sql: String, params: List[SqlParam] = Nil): RawQuery[T] =
    RawQuery[T](sql, params)

  /** Run a block within a transaction using this Query's dialect
    *
    * Example:
    * {{{
    * val query = Query(H2Dialect)
    * query.transaction {
    *   for {
    *     _ <- query[User].insert(user1).execute
    *     _ <- query[User].insert(user2).execute
    *   } yield ()
    * }
    * }}}
    */
  def transaction[R, A](block: ZIO[R & DbContext[D], SQLException, A])(using zio.Tag[D]): ZIO[R & DataSource, SQLException, A] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      Transaction.run(ds, dialect)(block)
    }

  /** Run with savepoint support within a transaction */
  def withSavepoint[R, A](name: String)(block: ZIO[R & DbContext[D], SQLException, A])(using zio.Tag[D]): ZIO[R & DbContext[D], SQLException, A] =
    Transaction.withSavepoint(name)(block)

  // ========== Schema Migration Methods ==========

  /** Migrate a table based on case class definition
    *
    * Example:
    * {{{
    * val query = Query(H2Dialect)
    * query.migrate[User]  // Creates or updates USERS table
    * }}}
    */
  inline def migrate[T <: Product]: ZIO[DataSource, SQLException, MigrationResult] =
    ${ SchemaMacro.migrateImpl[T]('dialect) }

  /** Preview migration DDL without executing
    *
    * Example:
    * {{{
    * val ddls = query.preview[User]
    * ddls.foreach(println)
    * }}}
    */
  inline def preview[T <: Product]: List[String] =
    ${ SchemaMacro.previewImpl[T]('dialect) }

  /** Generate CREATE TABLE DDL for a case class
    *
    * Example:
    * {{{
    * val ddl = query.createTableDDL[User]
    * println(ddl)
    * }}}
    */
  inline def createTableDDL[T <: Product]: String =
    ${ SchemaMacro.createTableDDLImpl[T]('dialect) }

  /** Read current table schema from database */
  def readTableSchema(tableName: String): ZIO[DataSource, SQLException, Option[TableDef]] =
    SchemaOps.readTableSchema(dialect, tableName)

  /** Execute DDL statements */
  def executeDDL(ddls: List[String]): ZIO[DataSource, SQLException, Unit] =
    SchemaOps.executeDDL(ddls)
}

object Query {

  /** 通用构造器 - 从 dialect 自动推导类型 */
  def apply[D <: Dialect](dialect: D): Query[D] = new Query[D](dialect)

  // Predefined common dialects
  val h2: Query[H2Dialect.type] = Query(H2Dialect)
}
