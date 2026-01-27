package sorm.unit

import munit.FunSuite
import sorm.schema.{SchemaDiff, TableDef, ColumnDef, IndexDef}
import sorm.ast.DataType
import sorm.dialect.{H2Dialect, PostgresDialect, MySQLDialect, SQLiteDialect}

/**
 * SchemaDiff 单元测试
 *
 * 测试模块: Schema 差异检测 (SchemaDiff.compare)
 * 测试原则: 纯函数测试，每种差异类型独立测试
 */
class SchemaDiffSpec extends FunSuite {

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

  // ========== compare - 差异检测 ==========

  test("compare - missing table -> CreateTable") {
    val diffs = SchemaDiff.compare(baseTable, None)
    assert(diffs.exists(_.isInstanceOf[SchemaDiff.CreateTable]))
  }

  test("compare - missing table also creates indexes") {
    val diffs = SchemaDiff.compare(baseTable, None)
    val indexDiffs = diffs.collect { case i: SchemaDiff.AddIndex => i }
    assertEquals(indexDiffs.length, 1)
  }

  test("compare - identical tables -> empty diffs") {
    val diffs = SchemaDiff.compare(baseTable, Some(baseTable))
    assert(diffs.isEmpty)
  }

  test("compare - new column -> AddColumn") {
    val expected = baseTable.copy(
      columns = baseTable.columns :+ ColumnDef("age", DataType.Integer, nullable = true)
    )
    val diffs = SchemaDiff.compare(expected, Some(baseTable))
    val addCols = diffs.collect { case a: SchemaDiff.AddColumn => a }
    assertEquals(addCols.length, 1)
    assertEquals(addCols.head.column.name, "age")
  }

  test("compare - type change -> AlterColumn") {
    val expected = baseTable.copy(
      columns = baseTable.columns.map { col =>
        if col.name == "name" then col.copy(dataType = DataType.Text)
        else col
      }
    )
    val diffs = SchemaDiff.compare(expected, Some(baseTable))
    val alterCols = diffs.collect { case a: SchemaDiff.AlterColumn => a }
    assertEquals(alterCols.length, 1)
    assertEquals(alterCols.head.column.name, "name")
  }

  test("compare - nullability change -> AlterColumn") {
    val expected = baseTable.copy(
      columns = baseTable.columns.map { col =>
        if col.name == "email" then col.copy(nullable = false)
        else col
      }
    )
    val diffs = SchemaDiff.compare(expected, Some(baseTable))
    val alterCols = diffs.collect { case a: SchemaDiff.AlterColumn => a }
    assertEquals(alterCols.length, 1)
    assertEquals(alterCols.head.column.name, "email")
  }

  test("compare - autoIncrement change -> AlterColumn") {
    val expected = baseTable.copy(
      columns = baseTable.columns.map { col =>
        if col.name == "id" then col.copy(autoIncrement = false)
        else col
      }
    )
    val diffs = SchemaDiff.compare(expected, Some(baseTable))
    val alterCols = diffs.collect { case a: SchemaDiff.AlterColumn => a }
    assertEquals(alterCols.length, 1)
    assertEquals(alterCols.head.column.name, "id")
  }

  test("compare - new index -> AddIndex") {
    val expected = baseTable.copy(
      indexes = baseTable.indexes :+ IndexDef("idx_name", List("name"), unique = false)
    )
    val diffs = SchemaDiff.compare(expected, Some(baseTable))
    val addIdxs = diffs.collect { case a: SchemaDiff.AddIndex => a }
    assertEquals(addIdxs.length, 1)
    assertEquals(addIdxs.head.index.name, "idx_name")
  }

  test("compare - index comparison is case-insensitive") {
    val actual = baseTable.copy(
      indexes = List(IndexDef("IDX_EMAIL", List("email"), unique = true))
    )
    val diffs = SchemaDiff.compare(baseTable, Some(actual))
    val addIdxs = diffs.collect { case a: SchemaDiff.AddIndex => a }
    assert(addIdxs.isEmpty)
  }

  test("compare - primary key addition -> AddPrimaryKey") {
    val expected = baseTable.copy(primaryKey = Some(List("id")))
    val actual = baseTable.copy(primaryKey = None)
    val diffs = SchemaDiff.compare(expected, Some(actual))
    val pkDiffs = diffs.collect { case a: SchemaDiff.AddPrimaryKey => a }
    assertEquals(pkDiffs.length, 1)
    assertEquals(pkDiffs.head.columns, List("id"))
  }

  test("compare - primary key removal -> DropPrimaryKey") {
    val expected = baseTable.copy(primaryKey = None)
    val actual = baseTable.copy(primaryKey = Some(List("id")))
    val diffs = SchemaDiff.compare(expected, Some(actual))
    val pkDiffs = diffs.collect { case d: SchemaDiff.DropPrimaryKey => d }
    assertEquals(pkDiffs.length, 1)
  }

  test("compare - primary key change -> DropPrimaryKey + AddPrimaryKey") {
    val expected = baseTable.copy(primaryKey = Some(List("id", "name")))
    val diffs = SchemaDiff.compare(expected, Some(baseTable))
    val dropPk = diffs.collect { case d: SchemaDiff.DropPrimaryKey => d }
    val addPk = diffs.collect { case a: SchemaDiff.AddPrimaryKey => a }
    assertEquals(dropPk.length, 1)
    assertEquals(addPk.length, 1)
    assertEquals(addPk.head.columns, List("id", "name"))
  }

  // ========== toStatement - 差异转 AST ==========

  test("toStatement - CreateTable -> CreateTableStmt") {
    val diff = SchemaDiff.CreateTable(baseTable)
    val stmt = diff.toStatement
    assertEquals(stmt.table, "users")
    assertEquals(stmt.columns.length, 3)
    assertEquals(stmt.primaryKey, Some(List("id")))
  }

  test("toStatement - DropTable -> DropTableStmt") {
    val diff = SchemaDiff.DropTable("users")
    val stmt = diff.toStatement
    assertEquals(stmt.table, "users")
  }

  test("toStatement - AddColumn -> AlterTableStmt") {
    val diff = SchemaDiff.AddColumn("users", ColumnDef("status", DataType.Varchar(50), nullable = true))
    val stmt = diff.toStatement
    assertEquals(stmt.table, "users")
  }

  test("toStatement - AddIndex -> CreateIndexStmt") {
    val diff = SchemaDiff.AddIndex("users", IndexDef("idx_name", List("name"), unique = false))
    val stmt = diff.toStatement
    assertEquals(stmt.name, "idx_name")
    assertEquals(stmt.table, "users")
    assertEquals(stmt.columns, List("name"))
    assertEquals(stmt.unique, false)
  }

  test("toStatement - DropIndex -> DropIndexStmt") {
    val diff = SchemaDiff.DropIndex("users", "idx_email")
    val stmt = diff.toStatement
    assertEquals(stmt.name, "idx_email")
    assertEquals(stmt.table, Some("users"))
  }

  test("toStatement - DropColumn -> AlterTableStmt") {
    val diff = SchemaDiff.DropColumn("users", "email")
    val stmt = diff.toStatement
    assertEquals(stmt.table, "users")
    assert(stmt.operation.isInstanceOf[sorm.ast.DropColumnOp])
  }

  test("toStatement - AlterColumn -> AlterTableStmt") {
    val diff = SchemaDiff.AlterColumn("users", ColumnDef("name", DataType.Text, nullable = true))
    val stmt = diff.toStatement
    assertEquals(stmt.table, "users")
    assert(stmt.operation.isInstanceOf[sorm.ast.AlterColumnOp])
  }

  test("toStatement - AddPrimaryKey -> AlterTableStmt") {
    val diff = SchemaDiff.AddPrimaryKey("users", List("id", "name"))
    val stmt = diff.toStatement
    assertEquals(stmt.table, "users")
    assert(stmt.operation.isInstanceOf[sorm.ast.AddPrimaryKeyOp])
  }

  test("toStatement - DropPrimaryKey -> AlterTableStmt") {
    val diff = SchemaDiff.DropPrimaryKey("users")
    val stmt = diff.toStatement
    assertEquals(stmt.table, "users")
    assert(stmt.operation.isInstanceOf[sorm.ast.DropPrimaryKeyOp])
  }

  // ========== toSql - 差异转 SQL (多方言) ==========

  test("toSql - H2: CreateTable") {
    val diff = SchemaDiff.CreateTable(baseTable)
    val sql = diff.toSql(H2Dialect)
    assert(sql.contains("CREATE TABLE"))
    assert(sql.contains("users"))
    assert(sql.contains("PRIMARY KEY"))
  }

  test("toSql - PostgreSQL: AddColumn") {
    val diff = SchemaDiff.AddColumn("users", ColumnDef("status", DataType.Varchar(50), nullable = true))
    val sql = diff.toSql(PostgresDialect)
    assert(sql.contains("ALTER TABLE"))
    assert(sql.contains("ADD COLUMN"))
    assert(sql.contains("status"))
  }

  test("toSql - MySQL: DropColumn") {
    val diff = SchemaDiff.DropColumn("users", "email")
    val sql = diff.toSql(MySQLDialect)
    assert(sql.contains("ALTER TABLE"))
    assert(sql.contains("DROP COLUMN"))
    assert(sql.contains("email"))
  }

  test("toSql - H2: AddIndex unique") {
    val diff = SchemaDiff.AddIndex("users", IndexDef("idx_email", List("email"), unique = true))
    val sql = diff.toSql(H2Dialect)
    assert(sql.contains("CREATE UNIQUE INDEX"))
    assert(sql.contains("idx_email"))
  }

  test("toSql - H2: AddIndex non-unique") {
    val diff = SchemaDiff.AddIndex("users", IndexDef("idx_name", List("name"), unique = false))
    val sql = diff.toSql(H2Dialect)
    assert(sql.contains("CREATE INDEX"))
    assert(!sql.contains("UNIQUE"))
  }

  test("toSql - PostgreSQL: DropTable") {
    val diff = SchemaDiff.DropTable("users")
    val sql = diff.toSql(PostgresDialect)
    assert(sql.contains("DROP TABLE"))
  }

  // ========== TableDef 辅助方法 ==========

  test("TableDef - columnNames returns all names") {
    assertEquals(baseTable.columnNames, List("id", "name", "email"))
  }

  test("TableDef - column returns column by name") {
    val col = baseTable.column("email")
    assert(col.isDefined)
    assertEquals(col.get.name, "email")
    assertEquals(col.get.dataType, DataType.Varchar(255))
  }

  test("TableDef - column returns None for non-existent") {
    assert(baseTable.column("nonexistent").isEmpty)
  }

  // ========== ColumnDef ==========

  test("ColumnDef - copy preserves all fields") {
    val col = ColumnDef("test", DataType.Integer, nullable = false, autoIncrement = true)
    val copied = col.copy(name = "test2")
    assertEquals(copied.name, "test2")
    assertEquals(copied.dataType, DataType.Integer)
    assertEquals(copied.nullable, false)
    assertEquals(copied.autoIncrement, true)
  }

  // ========== IndexDef ==========

  test("IndexDef - multi-column index toSql") {
    val diff = SchemaDiff.AddIndex("test", IndexDef("idx_composite", List("col1", "col2"), unique = false))
    val sql = diff.toSql(H2Dialect)
    assert(sql.contains("col1"))
    assert(sql.contains("col2"))
  }
}
