package sorm.unit

import zio.test.*
import zio.test.Assertion.*
import sorm.schema.{SchemaDiff, TableDef, ColumnDef, IndexDef}
import sorm.ast.DataType
import sorm.dialect.{H2Dialect, PostgresDialect, MySQLDialect, SQLiteDialect}

/**
 * SchemaDiff 单元测试
 *
 * 测试模块: Schema 差异检测 (SchemaDiff.compare)
 * 测试原则: 纯函数测试，每种差异类型独立测试
 *
 * 测试维度:
 * 1. compare - 差异检测
 *    - CreateTable (表不存在)
 *    - AddColumn (新增列)
 *    - AlterColumn (类型变化/可空性变化/自增变化)
 *    - AddIndex (新增索引)
 *    - AddPrimaryKey / DropPrimaryKey (主键变化)
 * 2. toStatement - 差异转 AST
 * 3. toSql - 差异转 SQL (多方言)
 */
object SchemaDiffSpec extends ZIOSpecDefault {

  // 测试用的表定义
  val baseTable = TableDef(
    name = "users",
    columns = List(
      ColumnDef("id", DataType.BigInt, nullable = false, autoIncrement = true),
      ColumnDef("name", DataType.Varchar(255), nullable = false),
      ColumnDef("email", DataType.Varchar(255), nullable = true)
    ),
    primaryKey = Some(List("id")),
    indexes = List(IndexDef("idx_email", List("email"), unique = true))
  )

  override def spec = suite("SchemaDiffSpec")(
    // ========== compare - 差异检测 ==========
    suite("SchemaDiff.compare")(
      // CreateTable
      test("missing table -> CreateTable") {
        val diffs = SchemaDiff.compare(baseTable, None)
        assertTrue(
          diffs.exists(_.isInstanceOf[SchemaDiff.CreateTable])
        )
      },

      test("missing table also creates indexes") {
        val diffs = SchemaDiff.compare(baseTable, None)
        val indexDiffs = diffs.collect { case i: SchemaDiff.AddIndex => i }
        assertTrue(indexDiffs.length == 1)
      },

      // Identical
      test("identical tables -> empty diffs") {
        val diffs = SchemaDiff.compare(baseTable, Some(baseTable))
        assertTrue(diffs.isEmpty)
      },

      // AddColumn
      test("new column -> AddColumn") {
        val expected = baseTable.copy(
          columns = baseTable.columns :+ ColumnDef("age", DataType.Integer, nullable = true)
        )
        val diffs = SchemaDiff.compare(expected, Some(baseTable))
        val addCols = diffs.collect { case a: SchemaDiff.AddColumn => a }
        assertTrue(
          addCols.length == 1,
          addCols.head.column.name == "age"
        )
      },

      // AlterColumn - type change
      test("type change -> AlterColumn") {
        val expected = baseTable.copy(
          columns = baseTable.columns.map { col =>
            if col.name == "name" then col.copy(dataType = DataType.Text)
            else col
          }
        )
        val diffs = SchemaDiff.compare(expected, Some(baseTable))
        val alterCols = diffs.collect { case a: SchemaDiff.AlterColumn => a }
        assertTrue(
          alterCols.length == 1,
          alterCols.head.column.name == "name"
        )
      },

      // AlterColumn - nullability change
      test("nullability change -> AlterColumn") {
        val expected = baseTable.copy(
          columns = baseTable.columns.map { col =>
            if col.name == "email" then col.copy(nullable = false)
            else col
          }
        )
        val diffs = SchemaDiff.compare(expected, Some(baseTable))
        val alterCols = diffs.collect { case a: SchemaDiff.AlterColumn => a }
        assertTrue(
          alterCols.length == 1,
          alterCols.head.column.name == "email"
        )
      },

      // AlterColumn - autoIncrement change
      test("autoIncrement change -> AlterColumn") {
        val expected = baseTable.copy(
          columns = baseTable.columns.map { col =>
            if col.name == "id" then col.copy(autoIncrement = false)
            else col
          }
        )
        val diffs = SchemaDiff.compare(expected, Some(baseTable))
        val alterCols = diffs.collect { case a: SchemaDiff.AlterColumn => a }
        assertTrue(
          alterCols.length == 1,
          alterCols.head.column.name == "id"
        )
      },

      // AddIndex
      test("new index -> AddIndex") {
        val expected = baseTable.copy(
          indexes = baseTable.indexes :+ IndexDef("idx_name", List("name"), unique = false)
        )
        val diffs = SchemaDiff.compare(expected, Some(baseTable))
        val addIdxs = diffs.collect { case a: SchemaDiff.AddIndex => a }
        assertTrue(
          addIdxs.length == 1,
          addIdxs.head.index.name == "idx_name"
        )
      },

      // Index comparison is case-insensitive
      test("index comparison is case-insensitive") {
        val actual = baseTable.copy(
          indexes = List(IndexDef("IDX_EMAIL", List("email"), unique = true))
        )
        val diffs = SchemaDiff.compare(baseTable, Some(actual))
        val addIdxs = diffs.collect { case a: SchemaDiff.AddIndex => a }
        assertTrue(addIdxs.isEmpty)
      },

      // AddPrimaryKey
      test("primary key addition -> AddPrimaryKey") {
        val expected = baseTable.copy(primaryKey = Some(List("id")))
        val actual = baseTable.copy(primaryKey = None)
        val diffs = SchemaDiff.compare(expected, Some(actual))
        val pkDiffs = diffs.collect { case a: SchemaDiff.AddPrimaryKey => a }
        assertTrue(
          pkDiffs.length == 1,
          pkDiffs.head.columns == List("id")
        )
      },

      // DropPrimaryKey
      test("primary key removal -> DropPrimaryKey") {
        val expected = baseTable.copy(primaryKey = None)
        val actual = baseTable.copy(primaryKey = Some(List("id")))
        val diffs = SchemaDiff.compare(expected, Some(actual))
        val pkDiffs = diffs.collect { case d: SchemaDiff.DropPrimaryKey => d }
        assertTrue(pkDiffs.length == 1)
      },

      // Primary key change
      test("primary key change -> DropPrimaryKey + AddPrimaryKey") {
        val expected = baseTable.copy(primaryKey = Some(List("id", "name")))
        val diffs = SchemaDiff.compare(expected, Some(baseTable))
        val dropPk = diffs.collect { case d: SchemaDiff.DropPrimaryKey => d }
        val addPk = diffs.collect { case a: SchemaDiff.AddPrimaryKey => a }
        assertTrue(
          dropPk.length == 1,
          addPk.length == 1,
          addPk.head.columns == List("id", "name")
        )
      }
    ),

    // ========== toStatement - 差异转 AST ==========
    suite("SchemaDiff.toStatement")(
      test("CreateTable -> CreateTableStmt") {
        val diff = SchemaDiff.CreateTable(baseTable)
        val stmt = diff.toStatement
        assertTrue(
          stmt.table == "users",
          stmt.columns.length == 3,
          stmt.primaryKey == Some(List("id"))
        )
      },

      test("DropTable -> DropTableStmt") {
        val diff = SchemaDiff.DropTable("users")
        val stmt = diff.toStatement
        assertTrue(stmt.table == "users")
      },

      test("AddColumn -> AlterTableStmt") {
        val diff = SchemaDiff.AddColumn("users", ColumnDef("status", DataType.Varchar(50), nullable = true))
        val stmt = diff.toStatement
        assertTrue(stmt.table == "users")
      },

      test("AddIndex -> CreateIndexStmt") {
        val diff = SchemaDiff.AddIndex("users", IndexDef("idx_name", List("name"), unique = false))
        val stmt = diff.toStatement
        assertTrue(
          stmt.name == "idx_name",
          stmt.table == "users",
          stmt.columns == List("name"),
          stmt.unique == false
        )
      },

      test("DropIndex -> DropIndexStmt") {
        val diff = SchemaDiff.DropIndex("users", "idx_email")
        val stmt = diff.toStatement
        assertTrue(
          stmt.name == "idx_email",
          stmt.table == Some("users")
        )
      },

      test("DropColumn -> AlterTableStmt") {
        val diff = SchemaDiff.DropColumn("users", "email")
        val stmt = diff.toStatement
        assertTrue(
          stmt.table == "users",
          stmt.operation.isInstanceOf[sorm.ast.DropColumnOp]
        )
      },

      test("AlterColumn -> AlterTableStmt") {
        val diff = SchemaDiff.AlterColumn("users", ColumnDef("name", DataType.Text, nullable = true))
        val stmt = diff.toStatement
        assertTrue(
          stmt.table == "users",
          stmt.operation.isInstanceOf[sorm.ast.AlterColumnOp]
        )
      },

      test("AddPrimaryKey -> AlterTableStmt") {
        val diff = SchemaDiff.AddPrimaryKey("users", List("id", "name"))
        val stmt = diff.toStatement
        assertTrue(
          stmt.table == "users",
          stmt.operation.isInstanceOf[sorm.ast.AddPrimaryKeyOp]
        )
      },

      test("DropPrimaryKey -> AlterTableStmt") {
        val diff = SchemaDiff.DropPrimaryKey("users")
        val stmt = diff.toStatement
        assertTrue(
          stmt.table == "users",
          stmt.operation.isInstanceOf[sorm.ast.DropPrimaryKeyOp]
        )
      }
    ),

    // ========== toSql - 差异转 SQL (多方言) ==========
    suite("SchemaDiff.toSql")(
      test("H2: CreateTable") {
        val diff = SchemaDiff.CreateTable(baseTable)
        val sql = diff.toSql(H2Dialect)
        assertTrue(
          sql.contains("CREATE TABLE"),
          sql.contains("users"),
          sql.contains("PRIMARY KEY")
        )
      },

      test("PostgreSQL: AddColumn") {
        val diff = SchemaDiff.AddColumn("users", ColumnDef("status", DataType.Varchar(50), nullable = true))
        val sql = diff.toSql(PostgresDialect)
        assertTrue(
          sql.contains("ALTER TABLE"),
          sql.contains("ADD COLUMN"),
          sql.contains("status")
        )
      },

      test("MySQL: DropColumn") {
        val diff = SchemaDiff.DropColumn("users", "email")
        val sql = diff.toSql(MySQLDialect)
        assertTrue(
          sql.contains("ALTER TABLE"),
          sql.contains("DROP COLUMN"),
          sql.contains("email")
        )
      },

      test("H2: AddIndex unique") {
        val diff = SchemaDiff.AddIndex("users", IndexDef("idx_email", List("email"), unique = true))
        val sql = diff.toSql(H2Dialect)
        assertTrue(
          sql.contains("CREATE UNIQUE INDEX"),
          sql.contains("idx_email")
        )
      },

      test("H2: AddIndex non-unique") {
        val diff = SchemaDiff.AddIndex("users", IndexDef("idx_name", List("name"), unique = false))
        val sql = diff.toSql(H2Dialect)
        assertTrue(
          sql.contains("CREATE INDEX"),
          !sql.contains("UNIQUE")
        )
      },

      test("PostgreSQL: DropTable") {
        val diff = SchemaDiff.DropTable("users")
        val sql = diff.toSql(PostgresDialect)
        assertTrue(sql.contains("DROP TABLE"))
      }
    ),

    // ========== TableDef 辅助方法 ==========
    suite("TableDef utilities")(
      test("columnNames returns all names") {
        assertTrue(baseTable.columnNames == List("id", "name", "email"))
      },

      test("column returns column by name") {
        val col = baseTable.column("email")
        assertTrue(
          col.isDefined,
          col.get.name == "email",
          col.get.dataType == DataType.Varchar(255)
        )
      },

      test("column returns None for non-existent") {
        assertTrue(baseTable.column("nonexistent").isEmpty)
      }
    ),

    // ========== ColumnDef ==========
    suite("ColumnDef")(
      test("copy preserves all fields") {
        val col = ColumnDef("test", DataType.Integer, nullable = false, autoIncrement = true)
        val copied = col.copy(name = "test2")
        assertTrue(
          copied.name == "test2",
          copied.dataType == DataType.Integer,
          copied.nullable == false,
          copied.autoIncrement == true
        )
      }
    ),

    // ========== IndexDef ==========
    suite("IndexDef")(
      test("multi-column index toSql") {
        val diff = SchemaDiff.AddIndex("test", IndexDef("idx_composite", List("col1", "col2"), unique = false))
        val sql = diff.toSql(H2Dialect)
        assertTrue(
          sql.contains("col1"),
          sql.contains("col2")
        )
      }
    )
  )
}
