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

  /** Read current table schema from database */
  def readTableSchema(dialect: Dialect, tableName: String): ZIO[DataSource, SQLException, Option[TableDef]] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          val metaData = conn.getMetaData
          val catalog = conn.getCatalog
          val schemaPattern = dialect.name match {
            case "PostgreSQL" => "public"
            case _ => null
          }

          // Check if table exists - try both original and uppercase
          var tableExists = false
          val tables = metaData.getTables(catalog, schemaPattern, tableName, Array("TABLE"))
          if (tables.next()) {
            tableExists = true
          }
          tables.close()

          if (!tableExists) {
            val tablesUpper = metaData.getTables(catalog, schemaPattern, tableName.toUpperCase, Array("TABLE"))
            if (tablesUpper.next()) {
              tableExists = true
            }
            tablesUpper.close()
          }

          if (!tableExists) {
            None
          } else {
            val actualTableName = tableName

            // Read columns
            val columnsRs = metaData.getColumns(catalog, schemaPattern, actualTableName, null)
            var columns = List.empty[ColumnDef]
            while (columnsRs.next()) {
              val colName = columnsRs.getString("COLUMN_NAME")
              val typeName = columnsRs.getString("TYPE_NAME")
              val nullable = columnsRs.getInt("NULLABLE") != java.sql.DatabaseMetaData.columnNoNulls
              val autoInc = columnsRs.getString("IS_AUTOINCREMENT") == "YES"
              val defaultVal = Option(columnsRs.getString("COLUMN_DEF"))

              columns = columns :+ ColumnDef(
                name = colName,
                dataType = sorm.ast.DataType.parse(typeName),
                nullable = nullable,
                autoIncrement = autoInc,
                defaultValue = defaultVal
              )
            }
            columnsRs.close()

            // If no columns found, try uppercase table name
            if (columns.isEmpty) {
              val columnsRsUpper = metaData.getColumns(catalog, schemaPattern, actualTableName.toUpperCase, null)
              while (columnsRsUpper.next()) {
                val colName = columnsRsUpper.getString("COLUMN_NAME")
                val typeName = columnsRsUpper.getString("TYPE_NAME")
                val nullable = columnsRsUpper.getInt("NULLABLE") != java.sql.DatabaseMetaData.columnNoNulls
                val autoInc = columnsRsUpper.getString("IS_AUTOINCREMENT") == "YES"
                val defaultVal = Option(columnsRsUpper.getString("COLUMN_DEF"))

                columns = columns :+ ColumnDef(
                  name = colName,
                  dataType = sorm.ast.DataType.parse(typeName),
                  nullable = nullable,
                  autoIncrement = autoInc,
                  defaultValue = defaultVal
                )
              }
              columnsRsUpper.close()
            }

            if (columns.isEmpty) {
              None
            } else {
              // Read primary key
              val pkRs = metaData.getPrimaryKeys(catalog, schemaPattern, actualTableName)
              var pkColumns = List.empty[(String, Int)]
              while (pkRs.next()) {
                val colName = pkRs.getString("COLUMN_NAME")
                val keySeq = pkRs.getInt("KEY_SEQ")
                pkColumns = pkColumns :+ (colName, keySeq)
              }
              pkRs.close()

              // Also try uppercase
              if (pkColumns.isEmpty) {
                val pkRsUpper = metaData.getPrimaryKeys(catalog, schemaPattern, actualTableName.toUpperCase)
                while (pkRsUpper.next()) {
                  val colName = pkRsUpper.getString("COLUMN_NAME")
                  val keySeq = pkRsUpper.getInt("KEY_SEQ")
                  pkColumns = pkColumns :+ (colName, keySeq)
                }
                pkRsUpper.close()
              }

              val primaryKey = if pkColumns.nonEmpty then
                Some(pkColumns.sortBy(_._2).map(_._1))
              else None

              // Read indexes - try original table name first
              val idxRs = metaData.getIndexInfo(catalog, schemaPattern, actualTableName, false, false)
              var indexMap = Map.empty[String, (Boolean, List[(String, Int)])]
              while (idxRs.next()) {
                val idxName = Option(idxRs.getString("INDEX_NAME")).getOrElse("")
                if (idxName.nonEmpty && !idxName.toUpperCase.contains("PRIMARY")) {
                  val unique = !idxRs.getBoolean("NON_UNIQUE")
                  val colName = idxRs.getString("COLUMN_NAME")
                  val ordinal = idxRs.getInt("ORDINAL_POSITION")
                  val existing = indexMap.getOrElse(idxName, (unique, List.empty))
                  indexMap = indexMap + (idxName -> (unique, existing._2 :+ (colName, ordinal)))
                }
              }
              idxRs.close()

              // Also try uppercase table name for indexes
              if (indexMap.isEmpty) {
                val idxRsUpper = metaData.getIndexInfo(catalog, schemaPattern, actualTableName.toUpperCase, false, false)
                while (idxRsUpper.next()) {
                  val idxName = Option(idxRsUpper.getString("INDEX_NAME")).getOrElse("")
                  if (idxName.nonEmpty && !idxName.toUpperCase.contains("PRIMARY")) {
                    val unique = !idxRsUpper.getBoolean("NON_UNIQUE")
                    val colName = idxRsUpper.getString("COLUMN_NAME")
                    val ordinal = idxRsUpper.getInt("ORDINAL_POSITION")
                    val existing = indexMap.getOrElse(idxName, (unique, List.empty))
                    indexMap = indexMap + (idxName -> (unique, existing._2 :+ (colName, ordinal)))
                  }
                }
                idxRsUpper.close()
              }

              val indexes = indexMap.map { case (name, (unique, cols)) =>
                IndexDef(name, cols.sortBy(_._2).map(_._1), unique)
              }.toList

              Some(TableDef(actualTableName, columns, primaryKey, indexes))
            }
          }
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
      diffs = SchemaDiff.compare(expected, actual)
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
