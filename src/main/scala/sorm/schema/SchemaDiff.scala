package sorm.schema

import sorm.dialect.Dialect
import sorm.ast.{
  Statement, CreateTableStmt, DropTableStmt, AlterTableStmt, CreateIndexStmt, DropIndexStmt,
  AddColumnOp, DropColumnOp, AlterColumnOp, AddPrimaryKeyOp, DropPrimaryKeyOp,
  ColumnDef as AstColumnDef
}

/** Schema difference operations */
sealed trait SchemaDiff {
  /** Convert to AST Statement */
  def toStatement: Statement

  /** Converts to SQL string via AST */
  def toSql(dialect: Dialect): String = dialect.render(toStatement).sql
}

object SchemaDiff {

  /** 比较默认值是否相等（规范化后比较）
    *
    * 两个 defaultValue 都是已渲染的 SQL 字符串，规范化后比较。
    * 需要处理不同数据库的格式差异，如：
    * - PostgreSQL: 'hello'::character varying → 'hello'
    * - 函数调用的大小写差异
    */
  private def defaultValuesEqual(expected: Option[String], actual: Option[String]): Boolean = {
    (expected, actual) match {
      case (None, None) => true
      case (Some(e), Some(a)) =>
        normalizeDefaultValue(e) == normalizeDefaultValue(a)
      case _ => false
    }
  }

  /** 规范化默认值字符串 */
  private def normalizeDefaultValue(s: String): String = {
    var normalized = s.trim.toUpperCase
    // PostgreSQL 类型后缀: 'value'::type → 'value'
    normalized = normalized.replaceAll("::[A-Z\\s]+", "")
    // 移除括号中的时区信息
    normalized = normalized.replaceAll("\\([^)]*\\)", "")
    normalized.trim
  }

  /** Convert schema ColumnDef to AST ColumnDef */
  private def schemaColToAst(col: ColumnDef): AstColumnDef =
    AstColumnDef(
      name = col.name,
      dataType = col.dataType,
      nullable = col.nullable,
      autoIncrement = col.autoIncrement,
      defaultValue = col.defaultValue  // 都是已渲染的 SQL 字符串
    )

  /** Create a new table */
  case class CreateTable(table: TableDef) extends SchemaDiff {
    def toStatement: CreateTableStmt =
      CreateTableStmt(
        table = table.name,
        columns = table.columns.map(schemaColToAst),
        primaryKey = table.primaryKey,
        ifNotExists = false
      )
  }

  /** Drop a table */
  case class DropTable(tableName: String) extends SchemaDiff {
    def toStatement: DropTableStmt =
      DropTableStmt(table = tableName, ifExists = false)
  }

  /** Add a column to existing table */
  case class AddColumn(tableName: String, column: ColumnDef) extends SchemaDiff {
    def toStatement: AlterTableStmt =
      AlterTableStmt(
        table = tableName,
        operation = AddColumnOp(schemaColToAst(column))
      )
  }

  /** Drop a column from table */
  case class DropColumn(tableName: String, columnName: String) extends SchemaDiff {
    def toStatement: AlterTableStmt =
      AlterTableStmt(
        table = tableName,
        operation = DropColumnOp(columnName)
      )
  }

  /** Alter a column's type or constraints */
  case class AlterColumn(tableName: String, column: ColumnDef) extends SchemaDiff {
    def toStatement: AlterTableStmt =
      AlterTableStmt(
        table = tableName,
        operation = AlterColumnOp(schemaColToAst(column))
      )
  }

  /** Add an index */
  case class AddIndex(tableName: String, index: IndexDef) extends SchemaDiff {
    def toStatement: CreateIndexStmt =
      CreateIndexStmt(
        name = index.name,
        table = tableName,
        columns = index.columns,
        unique = index.unique,
        ifNotExists = false
      )
  }

  /** Drop an index */
  case class DropIndex(tableName: String, indexName: String) extends SchemaDiff {
    def toStatement: DropIndexStmt =
      DropIndexStmt(
        name = indexName,
        table = Some(tableName),  // Always include table name for MySQL compatibility
        ifExists = false
      )
  }

  /** Add primary key constraint */
  case class AddPrimaryKey(tableName: String, columns: List[String]) extends SchemaDiff {
    def toStatement: AlterTableStmt =
      AlterTableStmt(
        table = tableName,
        operation = AddPrimaryKeyOp(columns)
      )
  }

  /** Drop primary key constraint */
  case class DropPrimaryKey(tableName: String) extends SchemaDiff {
    def toStatement: AlterTableStmt =
      AlterTableStmt(
        table = tableName,
        operation = DropPrimaryKeyOp()
      )
  }

  /** Calculate differences between expected and actual schema
    *
    * 比较两个 TableDef 的结构差异，返回需要执行的 DDL 操作列表。
    *
    * 设计说明：
    * - Expected schema: defaultValue 已在宏生成时用 dialect 渲染为 SQL 字符串
    * - Actual schema: defaultValue 是数据库返回的原始字符串
    * - 比较时: 直接比较字符串（规范化后）
    *
    * @param expected 预期的表定义（从代码生成）
    * @param actual 实际的表定义（从数据库读取），None 表示表不存在
    */
  def compare(expected: TableDef, actual: Option[TableDef]): List[SchemaDiff] = {
    actual match {
      case None =>
        // Table doesn't exist, create it and add indexes
        val createTable = CreateTable(expected)
        val createIndexes = expected.indexes.map(idx => AddIndex(expected.name, idx))
        createTable :: createIndexes

      case Some(actualTable) =>
        var diffs = List.empty[SchemaDiff]

        // Check for new columns
        val actualColNames = actualTable.columnNames.toSet

        // Columns to add
        expected.columns.filterNot(c => actualColNames.contains(c.name)).foreach { col =>
          diffs = diffs :+ AddColumn(expected.name, col)
        }

        // Columns to alter (type, nullability, auto-increment, or defaultValue changed)
        expected.columns.filter(c => actualColNames.contains(c.name)).foreach { expectedCol =>
          actualTable.column(expectedCol.name).foreach { actualCol =>
            // 默认值比较：直接比较字符串（规范化后）
            val defaultChanged = !defaultValuesEqual(expectedCol.defaultValue, actualCol.defaultValue)

            if (expectedCol.dataType != actualCol.dataType ||
                expectedCol.nullable != actualCol.nullable ||
                expectedCol.autoIncrement != actualCol.autoIncrement ||
                defaultChanged) {
              diffs = diffs :+ AlterColumn(expected.name, expectedCol)
            }
          }
        }

        // Check primary key
        (expected.primaryKey, actualTable.primaryKey) match {
          case (None, Some(_)) =>
            diffs = diffs :+ DropPrimaryKey(expected.name)
          case (Some(expectedPk), None) =>
            diffs = diffs :+ AddPrimaryKey(expected.name, expectedPk)
          case (Some(expectedPk), Some(actualPk)) =>
            if (expectedPk != actualPk) {
              diffs = diffs :+ DropPrimaryKey(expected.name)
              diffs = diffs :+ AddPrimaryKey(expected.name, expectedPk)
            }
          case (None, None) =>
        }

        // Check indexes (case-insensitive comparison for database compatibility)
        val actualIndexNames = actualTable.indexes.map(_.name.toUpperCase).toSet

        // Indexes to add
        expected.indexes.filterNot(i => actualIndexNames.contains(i.name.toUpperCase)).foreach { idx =>
          diffs = diffs :+ AddIndex(expected.name, idx)
        }

        diffs
    }
  }
}
