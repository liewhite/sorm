package sorm.schema

import sorm.dialect.Dialect
import zio.*
import javax.sql.DataSource
import java.sql.SQLException

/** Migration result */
case class MigrationResult(
  tableName: String,
  diffs: List[SchemaDiff],
  executedDDLs: List[String],
  success: Boolean,
  error: Option[String] = None
)

/** Internal schema operations - runtime logic for migrations */
private[sorm] object SchemaOps {

  /** Read current table schema from database
    * 委托给 dialect.readTableSchema
    */
  def readTableSchema(dialect: Dialect, tableName: String): ZIO[DataSource, SQLException, Option[TableDef]] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          dialect.readTableSchema(conn, tableName)
        } finally {
          conn.close()
        }
      }.refineToOrDie[SQLException]
    }

  /** Execute DDL statements using pure JDBC */
  def executeDDL(ddls: List[String]): ZIO[DataSource, SQLException, Unit] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          // Some DDL operations (like ALTER COLUMN in H2) may contain multiple statements separated by ";\n"
          // Split them and execute individually
          ddls.flatMap(_.split(";\\s*\n").map(_.trim).filter(_.nonEmpty)).foreach { ddl =>
            val stmt = conn.createStatement()
            try {
              stmt.execute(ddl)
            } finally {
              stmt.close()
            }
          }
        } finally {
          conn.close()
        }
      }.refineToOrDie[SQLException]
    }

  /** Execute migration with a given expected schema */
  def executeMigration(dialect: Dialect, expected: TableDef): ZIO[DataSource, SQLException, MigrationResult] = {
    for {
      actual <- readTableSchema(dialect, expected.name)
      diffs = SchemaDiff.compare(expected, actual, dialect)
      // Convert SchemaDiff to AST Statement, then render via Dialect
      ddls = diffs.map(diff => dialect.render(diff.toStatement).sql)
      result <- if ddls.isEmpty then
        ZIO.succeed(MigrationResult(expected.name, diffs, ddls, true))
      else
        executeDDL(ddls).as(MigrationResult(expected.name, diffs, ddls, true))
          .catchAll { e =>
            ZIO.succeed(MigrationResult(expected.name, diffs, ddls, false, Some(e.getMessage)))
          }
    } yield result
  }
}
