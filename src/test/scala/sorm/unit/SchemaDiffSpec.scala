package sorm.unit

import zio.*
import zio.test.*
import zio.test.Assertion.*
import sorm.schema.{SchemaDiff, TableDef, ColumnDef, IndexDef}
import sorm.ast.DataType
import sorm.dialect.{H2Dialect, PostgresDialect, MySQLDialect, SQLiteDialect}

/**
 * 单元测试: SchemaDiff
 *
 * 测试维度: Schema 变更检测和 DDL 生成
 * 纯函数测试，无需数据库连接
 */
object SchemaDiffSpec extends ZIOSpecDefault {

  // 测试用的表定义
  val userTable = TableDef(
    name = "users",
    columns = List(
      ColumnDef("id", DataType.BigInt, nullable = false, autoIncrement = true),
      ColumnDef("name", DataType.Varchar(255), nullable = false),
      ColumnDef("email", DataType.Varchar(255), nullable = true),
      ColumnDef("age", DataType.Integer, nullable = true)
    ),
    primaryKey = Some(List("id")),
    indexes = List(
      IndexDef("idx_email", List("email"), unique = true)
    )
  )

  override def spec = suite("SchemaDiffSpec")(
    suite("SchemaDiff.compare")(
      test("missing table returns CreateTable") {
        val diffs = SchemaDiff.compare(userTable, None)
        assertTrue(
          diffs.nonEmpty,
          diffs.head.isInstanceOf[SchemaDiff.CreateTable]
        )
      },

      test("missing table also returns AddIndex for each index") {
        val diffs = SchemaDiff.compare(userTable, None)
        val indexDiffs = diffs.collect { case i: SchemaDiff.AddIndex => i }
        assertTrue(indexDiffs.length == 1)
      },

      test("identical tables return empty diffs") {
        val diffs = SchemaDiff.compare(userTable, Some(userTable))
        assertTrue(diffs.isEmpty)
      },

      test("new column returns AddColumn") {
        val existingTable = userTable.copy(
          columns = userTable.columns.filterNot(_.name == "age")
        )
        val diffs = SchemaDiff.compare(userTable, Some(existingTable))
        val addColDiffs = diffs.collect { case a: SchemaDiff.AddColumn => a }
        assertTrue(
          addColDiffs.length == 1,
          addColDiffs.head.column.name == "age"
        )
      },

      test("type change returns AlterColumn") {
        val existingTable = userTable.copy(
          columns = userTable.columns.map { col =>
            if (col.name == "age") col.copy(dataType = DataType.BigInt)
            else col
          }
        )
        val diffs = SchemaDiff.compare(userTable, Some(existingTable))
        val alterDiffs = diffs.collect { case a: SchemaDiff.AlterColumn => a }
        assertTrue(
          alterDiffs.length == 1,
          alterDiffs.head.column.name == "age"
        )
      },

      test("nullability change returns AlterColumn") {
        val existingTable = userTable.copy(
          columns = userTable.columns.map { col =>
            if (col.name == "name") col.copy(nullable = true)
            else col
          }
        )
        val diffs = SchemaDiff.compare(userTable, Some(existingTable))
        val alterDiffs = diffs.collect { case a: SchemaDiff.AlterColumn => a }
        assertTrue(
          alterDiffs.length == 1,
          alterDiffs.head.column.name == "name"
        )
      },

      test("autoIncrement change returns AlterColumn") {
        val existingTable = userTable.copy(
          columns = userTable.columns.map { col =>
            if (col.name == "id") col.copy(autoIncrement = false)
            else col
          }
        )
        val diffs = SchemaDiff.compare(userTable, Some(existingTable))
        val alterDiffs = diffs.collect { case a: SchemaDiff.AlterColumn => a }
        assertTrue(
          alterDiffs.length == 1,
          alterDiffs.head.column.name == "id"
        )
      },

      test("new index returns AddIndex") {
        val existingTable = userTable.copy(indexes = Nil)
        val diffs = SchemaDiff.compare(userTable, Some(existingTable))
        val indexDiffs = diffs.collect { case a: SchemaDiff.AddIndex => a }
        assertTrue(
          indexDiffs.length == 1,
          indexDiffs.head.index.name == "idx_email"
        )
      },

      test("index comparison is case-insensitive") {
        val existingTable = userTable.copy(
          indexes = List(IndexDef("IDX_EMAIL", List("email"), unique = true))
        )
        val diffs = SchemaDiff.compare(userTable, Some(existingTable))
        val indexDiffs = diffs.collect { case a: SchemaDiff.AddIndex => a }
        assertTrue(indexDiffs.isEmpty)
      },

      test("primary key addition returns AddPrimaryKey") {
        val existingTable = userTable.copy(primaryKey = None)
        val diffs = SchemaDiff.compare(userTable, Some(existingTable))
        val pkDiffs = diffs.collect { case a: SchemaDiff.AddPrimaryKey => a }
        assertTrue(
          pkDiffs.length == 1,
          pkDiffs.head.columns == List("id")
        )
      },

      test("primary key removal returns DropPrimaryKey") {
        val tableWithPk = userTable.copy(primaryKey = Some(List("id")))
        val existingWithPk = userTable.copy(primaryKey = Some(List("id", "name")))
        val diffs = SchemaDiff.compare(tableWithPk.copy(primaryKey = None), Some(existingWithPk))
        val dropPkDiffs = diffs.collect { case d: SchemaDiff.DropPrimaryKey => d }
        assertTrue(dropPkDiffs.length == 1)
      },

      test("primary key change returns DropPrimaryKey then AddPrimaryKey") {
        val newPk = userTable.copy(primaryKey = Some(List("id", "name")))
        val diffs = SchemaDiff.compare(newPk, Some(userTable))
        val dropPkDiffs = diffs.collect { case d: SchemaDiff.DropPrimaryKey => d }
        val addPkDiffs = diffs.collect { case a: SchemaDiff.AddPrimaryKey => a }
        assertTrue(
          dropPkDiffs.length == 1,
          addPkDiffs.length == 1,
          addPkDiffs.head.columns == List("id", "name")
        )
      }
    ),

    suite("SchemaDiff.toStatement")(
      test("CreateTable generates CreateTableStmt") {
        val diff = SchemaDiff.CreateTable(userTable)
        val stmt = diff.toStatement
        assertTrue(
          stmt.table == "users",
          stmt.columns.length == 4,
          stmt.primaryKey == Some(List("id"))
        )
      },

      test("DropTable generates DropTableStmt") {
        val diff = SchemaDiff.DropTable("users")
        val stmt = diff.toStatement
        assertTrue(
          stmt.table == "users",
          stmt.ifExists == false
        )
      },

      test("AddColumn generates AlterTableStmt with AddColumnOp") {
        val col = ColumnDef("status", DataType.Varchar(50), nullable = true)
        val diff = SchemaDiff.AddColumn("users", col)
        val stmt = diff.toStatement
        assertTrue(stmt.table == "users")
      },

      test("DropColumn generates AlterTableStmt with DropColumnOp") {
        val diff = SchemaDiff.DropColumn("users", "email")
        val stmt = diff.toStatement
        assertTrue(stmt.table == "users")
      },

      test("AlterColumn generates AlterTableStmt with AlterColumnOp") {
        val col = ColumnDef("email", DataType.Text, nullable = true)
        val diff = SchemaDiff.AlterColumn("users", col)
        val stmt = diff.toStatement
        assertTrue(stmt.table == "users")
      },

      test("AddIndex generates CreateIndexStmt") {
        val idx = IndexDef("idx_name", List("name"), unique = false)
        val diff = SchemaDiff.AddIndex("users", idx)
        val stmt = diff.toStatement
        assertTrue(
          stmt.name == "idx_name",
          stmt.table == "users",
          stmt.columns == List("name"),
          stmt.unique == false
        )
      },

      test("DropIndex generates DropIndexStmt") {
        val diff = SchemaDiff.DropIndex("users", "idx_email")
        val stmt = diff.toStatement
        assertTrue(
          stmt.name == "idx_email",
          stmt.table == Some("users")
        )
      },

      test("AddPrimaryKey generates AlterTableStmt with AddPrimaryKeyOp") {
        val diff = SchemaDiff.AddPrimaryKey("users", List("id"))
        val stmt = diff.toStatement
        assertTrue(stmt.table == "users")
      },

      test("DropPrimaryKey generates AlterTableStmt with DropPrimaryKeyOp") {
        val diff = SchemaDiff.DropPrimaryKey("users")
        val stmt = diff.toStatement
        assertTrue(stmt.table == "users")
      }
    ),

    suite("SchemaDiff.toSql")(
      test("CreateTable renders correctly for H2") {
        val diff = SchemaDiff.CreateTable(userTable)
        val sql = diff.toSql(H2Dialect)
        assertTrue(
          sql.contains("CREATE TABLE"),
          sql.contains("users"),
          sql.contains("PRIMARY KEY")
        )
      },

      test("AddColumn renders correctly for PostgreSQL") {
        val col = ColumnDef("status", DataType.Varchar(50), nullable = true)
        val diff = SchemaDiff.AddColumn("users", col)
        val sql = diff.toSql(PostgresDialect)
        assertTrue(
          sql.contains("ALTER TABLE"),
          sql.contains("ADD COLUMN"),
          sql.contains("status")
        )
      },

      test("DropColumn renders correctly for MySQL") {
        val diff = SchemaDiff.DropColumn("users", "email")
        val sql = diff.toSql(MySQLDialect)
        assertTrue(
          sql.contains("ALTER TABLE"),
          sql.contains("DROP COLUMN"),
          sql.contains("email")
        )
      },

      test("AddIndex renders unique correctly") {
        val idx = IndexDef("idx_email", List("email"), unique = true)
        val diff = SchemaDiff.AddIndex("users", idx)
        val sql = diff.toSql(H2Dialect)
        assertTrue(
          sql.contains("CREATE UNIQUE INDEX"),
          sql.contains("idx_email")
        )
      },

      test("AddIndex renders non-unique correctly") {
        val idx = IndexDef("idx_name", List("name"), unique = false)
        val diff = SchemaDiff.AddIndex("users", idx)
        val sql = diff.toSql(H2Dialect)
        assertTrue(
          sql.contains("CREATE INDEX"),
          !sql.contains("UNIQUE")
        )
      }
    ),

    suite("TableDef")(
      test("columnNames returns all column names") {
        assertTrue(
          userTable.columnNames == List("id", "name", "email", "age")
        )
      },

      test("column returns column by name") {
        val col = userTable.column("email")
        assertTrue(
          col.isDefined,
          col.get.name == "email",
          col.get.dataType == DataType.Varchar(255)
        )
      },

      test("column returns None for non-existent column") {
        val col = userTable.column("nonexistent")
        assertTrue(col.isEmpty)
      }
    ),

    suite("ColumnDef")(
      test("copy preserves all fields") {
        val col = ColumnDef("test", DataType.Integer, nullable = false, autoIncrement = true, Some("0"))
        val copied = col.copy(name = "test2")
        assertTrue(
          copied.name == "test2",
          copied.dataType == DataType.Integer,
          copied.nullable == false,
          copied.autoIncrement == true,
          copied.defaultValue == Some("0")
        )
      }
    ),

    suite("IndexDef")(
      test("multi-column index") {
        val idx = IndexDef("idx_composite", List("col1", "col2"), unique = false)
        val diff = SchemaDiff.AddIndex("test_table", idx)
        val sql = diff.toSql(H2Dialect)
        assertTrue(
          sql.contains("col1"),
          sql.contains("col2")
        )
      }
    )
  )
}
