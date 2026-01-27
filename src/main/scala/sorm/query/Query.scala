package sorm.query

import io.agroal.api.AgroalDataSource
import sorm.ast.SqlParam
import sorm.connection.{ConnectionPool, PoolConfig}
import sorm.dialect.{Dialect, H2Dialect}
import sorm.query.dsl.{TableQuery, RawQuery}
import sorm.codec.Decoder
import sorm.`macro`.QueryStepMacro
import sorm.schema.{MigrationResult, SchemaMacro, TableDef}
import java.sql.{Connection, SQLException}

/** Query Builder - 自带连接池的查询入口
  *
  * @tparam D Dialect 类型参数，用于编译时类型安全
  *
  * 使用示例:
  * {{{
  * val query = Query(PoolConfig.h2InMemory("test"), H2Dialect)
  * try {
  *   // DSL 构建查询，execute 在 Query 上调用
  *   query.execute(query[User].filter(_.age > 18))  // Either[SQLException, List[User]]
  * } finally {
  *   query.close()
  * }
  *
  * // 或使用 Using 模式
  * Query.using(PoolConfig.h2InMemory("test"), H2Dialect) { query =>
  *   query.execute(query[User].filter(_.age > 18))
  * }
  * }}}
  */
class Query[D <: Dialect] private[query] (
  val dialect: D,
  private val dataSource: AgroalDataSource
) extends AutoCloseable {

  /** Query 入口 - 编译时展开为 TableQuery[T, D] */
  inline def apply[T <: Product]: TableQuery[T, D] = ${ QueryStepMacro.queryImpl[T, D]('{ dialect }) }

  /** 原始 SQL 查询 */
  def raw[T: Decoder](sql: String, params: List[SqlParam] = Nil): RawQuery[T] =
    RawQuery[T](sql, params)

  // ========== Execute Methods ==========

  /** 执行查询/操作 */
  def execute[Op](op: Op)(using e: Execute[Op]): Either[SQLException, e.Result] =
    e.run(op, this)

  /** 执行并获取单个结果 */
  def executeSingle[Op, T](op: Op)(using e: Execute.Aux[Op, List[T]]): Either[SQLException, T] =
    execute(op).flatMap {
      case head :: Nil => Right(head)
      case Nil => Left(new SQLException("Expected single result but got none"))
      case list => Left(new SQLException(s"Expected single result but got ${list.size}"))
    }

  /** 执行并获取可选结果 */
  def executeOption[Op, T](op: Op)(using e: Execute.Aux[Op, List[T]]): Either[SQLException, Option[T]] =
    execute(op).map(_.headOption)

  // ========== Connection Management ==========

  /** 获取连接执行操作 */
  private[sorm] def withConnection[A](f: Connection => A): Either[SQLException, A] =
    try {
      val conn = dataSource.getConnection()
      try Right(f(conn))
      finally conn.close()
    } catch {
      case e: SQLException => Left(e)
    }

  /** 在事务中执行操作 */
  def transaction[A](block: Query[D] => Either[SQLException, A]): Either[SQLException, A] = {
    try {
      val conn = dataSource.getConnection()
      conn.setAutoCommit(false)
      try {
        val txQuery = Query.transactional(dialect, conn)
        block(txQuery) match {
          case Right(a) =>
            conn.commit()
            Right(a)
          case Left(e) =>
            conn.rollback()
            Left(e)
        }
      } finally {
        conn.setAutoCommit(true)
        conn.close()
      }
    } catch {
      case e: SQLException => Left(e)
    }
  }

  // ========== Schema Migration Methods ==========

  /** Migrate a table based on case class definition */
  inline def migrate[T <: Product]: Either[SQLException, MigrationResult] =
    ${ SchemaMacro.migrateImpl[T]('{ this }) }

  /** Preview migration DDL without executing */
  inline def preview[T <: Product]: List[String] =
    ${ SchemaMacro.previewImpl[T]('dialect) }

  /** Generate CREATE TABLE DDL for a case class */
  inline def createTableDDL[T <: Product]: String =
    ${ SchemaMacro.createTableDDLImpl[T]('dialect) }

  /** Read current table schema from database */
  def readTableSchema(tableName: String): Either[SQLException, Option[TableDef]] =
    withConnection { conn =>
      dialect.readTableSchema(conn, tableName)
    }

  /** Execute DDL statements */
  def executeDDL(ddls: List[String]): Either[SQLException, Unit] =
    withConnection { conn =>
      ddls.flatMap(_.split(";\\s*\n").map(_.trim).filter(_.nonEmpty)).foreach { ddl =>
        val stmt = conn.createStatement()
        try stmt.execute(ddl)
        finally stmt.close()
      }
    }

  /** 关闭连接池 */
  def close(): Unit = dataSource.close()
}

object Query {

  /** 创建 Query - 从配置创建连接池 */
  def apply[D <: Dialect](config: PoolConfig, dialect: D): Query[D] = {
    val ds = ConnectionPool.create(config)
    new Query[D](dialect, ds)
  }

  /** Using 模式 - 自动管理连接池生命周期 */
  def using[D <: Dialect, A](config: PoolConfig, dialect: D)(block: Query[D] => A): A = {
    val query = apply(config, dialect)
    try block(query)
    finally query.close()
  }

  /** 事务专用 Query（复用连接） */
  private[query] def transactional[D <: Dialect](dialect: D, conn: Connection): Query[D] = {
    new Query[D](dialect, null) {
      override private[sorm] def withConnection[A](f: Connection => A): Either[SQLException, A] =
        try Right(f(conn))
        catch { case e: SQLException => Left(e) }

      override def close(): Unit = () // 不关闭，由事务管理
    }
  }

  // 便捷构造器
  def h2(config: PoolConfig): Query[H2Dialect.type] = apply(config, H2Dialect)
  def h2InMemory(dbName: String = "test"): Query[H2Dialect.type] = apply(PoolConfig.h2InMemory(dbName), H2Dialect)

  /** 默认 H2 内存数据库 - 用于测试/开发 */
  lazy val h2: Query[H2Dialect.type] = h2InMemory("default")
}
