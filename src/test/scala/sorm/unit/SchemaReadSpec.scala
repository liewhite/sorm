package sorm.unit

import munit.FunSuite
import sorm.query.Query
import sorm.ast.DataType
import sorm.dialect.H2Dialect
import org.h2.jdbcx.JdbcDataSource

/**
 * 数据库 Schema 读取单元测试
 *
 * 测试模块: Schema 读取 (readTableSchema)
 * 测试原则: 每种类型/特性独立测试
 *
 * 测试维度:
 * 1. 基础数据类型读取 (VARCHAR, TEXT, INTEGER, BIGINT, DECIMAL, BOOLEAN, etc.)
 * 2. 主键读取
 * 3. 自增读取
 * 4. 索引读取
 * 5. 可空性读取
 */
class SchemaReadSpec extends FunSuite {

  import scala.compiletime.uninitialized
  var query: Query[H2Dialect.type] = uninitialized

  override def beforeAll(): Unit = {
    query = Query.h2InMemory("schema_read_test")
  }

  override def afterAll(): Unit = {
    query.close()
  }

  def cleanAndCreateTable(tableName: String, ddl: String): Unit = {
    query.executeDDL(List(s"DROP TABLE IF EXISTS $tableName"))
    // Handle multiple statements in ddl (separated by semicolons)
    ddl.split(";").map(_.trim).filter(_.nonEmpty).foreach { stmt =>
      query.executeDDL(List(stmt))
    }
  }

  // ========== 基础数据类型读取 ==========

  test("DataType reading - VARCHAR type") {
    cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col VARCHAR(100))")
    val schema = query.readTableSchema("TYPE_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("COL").exists(_.dataType match {
      case DataType.Varchar(_) => true
      case _ => false
    }))
  }

  test("DataType reading - TEXT/CLOB type reads as Varchar or Text") {
    cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col CLOB)")
    val schema = query.readTableSchema("TYPE_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("COL").exists(col =>
      col.dataType == DataType.Text || col.dataType.isInstanceOf[DataType.Varchar]
    ))
  }

  test("DataType reading - INTEGER type") {
    cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col INTEGER)")
    val schema = query.readTableSchema("TYPE_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("COL").exists(_.dataType == DataType.Integer))
  }

  test("DataType reading - BIGINT type") {
    cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col BIGINT)")
    val schema = query.readTableSchema("TYPE_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("COL").exists(_.dataType == DataType.BigInt))
  }

  test("DataType reading - DECIMAL type with precision") {
    cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col DECIMAL(10, 2))")
    val schema = query.readTableSchema("TYPE_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("COL").exists(_.dataType match {
      case DataType.Decimal(p, s) => p == 10 && s == 2
      case _ => false
    }))
  }

  test("DataType reading - BOOLEAN type") {
    cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col BOOLEAN)")
    val schema = query.readTableSchema("TYPE_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("COL").exists(_.dataType == DataType.Boolean))
  }

  test("DataType reading - DOUBLE type") {
    cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col DOUBLE)")
    val schema = query.readTableSchema("TYPE_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("COL").exists(_.dataType == DataType.Double))
  }

  test("DataType reading - TIMESTAMP type") {
    cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col TIMESTAMP WITH TIME ZONE)")
    val schema = query.readTableSchema("TYPE_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("COL").exists(_.dataType == DataType.Timestamptz))
  }

  test("DataType reading - UUID type") {
    cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col UUID)")
    val schema = query.readTableSchema("TYPE_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("COL").exists(_.dataType == DataType.Uuid))
  }

  test("DataType reading - BINARY type") {
    cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col BINARY(16))")
    val schema = query.readTableSchema("TYPE_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("COL").exists(_.dataType == DataType.Bytea))
  }

  // ========== 主键读取 ==========

  test("Primary key reading - single column primary key") {
    cleanAndCreateTable("PK_TEST", "CREATE TABLE PK_TEST (id BIGINT PRIMARY KEY, name VARCHAR(100))")
    val schema = query.readTableSchema("PK_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.primaryKey.exists(_.map(_.toUpperCase).contains("ID")))
  }

  test("Primary key reading - composite primary key") {
    cleanAndCreateTable("PK_TEST", "CREATE TABLE PK_TEST (part1 INT, part2 INT, PRIMARY KEY (part1, part2))")
    val schema = query.readTableSchema("PK_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.primaryKey.exists(pk => pk.length == 2))
  }

  test("Primary key reading - table without primary key") {
    cleanAndCreateTable("PK_TEST", "CREATE TABLE PK_TEST (col1 INT, col2 VARCHAR(100))")
    val schema = query.readTableSchema("PK_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.primaryKey.isEmpty || schema.toOption.get.get.primaryKey.exists(_.isEmpty))
  }

  // ========== 自增读取 ==========

  test("Auto-increment reading - auto-increment column") {
    cleanAndCreateTable("AI_TEST", "CREATE TABLE AI_TEST (id BIGINT AUTO_INCREMENT PRIMARY KEY)")
    val schema = query.readTableSchema("AI_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("ID").exists(_.autoIncrement))
  }

  test("Auto-increment reading - non-auto-increment column") {
    cleanAndCreateTable("AI_TEST", "CREATE TABLE AI_TEST (id BIGINT PRIMARY KEY)")
    val schema = query.readTableSchema("AI_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("ID").exists(!_.autoIncrement))
  }

  // ========== 可空性读取 ==========

  test("Nullability reading - NOT NULL column") {
    cleanAndCreateTable("NULL_TEST", "CREATE TABLE NULL_TEST (col VARCHAR(100) NOT NULL)")
    val schema = query.readTableSchema("NULL_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("COL").exists(!_.nullable))
  }

  test("Nullability reading - nullable column (default)") {
    cleanAndCreateTable("NULL_TEST", "CREATE TABLE NULL_TEST (col VARCHAR(100))")
    val schema = query.readTableSchema("NULL_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.column("COL").exists(_.nullable))
  }

  // ========== 索引读取 ==========

  test("Index reading - simple index") {
    cleanAndCreateTable("IDX_TEST",
      """CREATE TABLE IDX_TEST (id BIGINT, name VARCHAR(100));
         CREATE INDEX idx_name ON IDX_TEST (name)""")
    val schema = query.readTableSchema("IDX_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.indexes.exists(_.name.toUpperCase == "IDX_NAME"))
  }

  test("Index reading - unique index") {
    cleanAndCreateTable("IDX_TEST",
      """CREATE TABLE IDX_TEST (id BIGINT, email VARCHAR(100));
         CREATE UNIQUE INDEX idx_email ON IDX_TEST (email)""")
    val schema = query.readTableSchema("IDX_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.indexes.exists(idx => idx.name.toUpperCase == "IDX_EMAIL" && idx.unique))
  }

  test("Index reading - composite index") {
    cleanAndCreateTable("IDX_TEST",
      """CREATE TABLE IDX_TEST (col1 INT, col2 INT);
         CREATE INDEX idx_composite ON IDX_TEST (col1, col2)""")
    val schema = query.readTableSchema("IDX_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assert(schema.toOption.get.get.indexes.exists(idx => idx.columns.length == 2))
  }

  // ========== 表不存在 ==========

  test("Non-existent table - returns None for non-existent table") {
    val schema = query.readTableSchema("NON_EXISTENT_TABLE_XYZ123")
    assert(schema.isRight)
    assert(schema.toOption.get.isEmpty)
  }

  // ========== 列名读取 ==========

  test("Column names - all column names are read") {
    cleanAndCreateTable("COL_TEST",
      "CREATE TABLE COL_TEST (id BIGINT, name VARCHAR(100), age INT, email VARCHAR(200))")
    val schema = query.readTableSchema("COL_TEST")
    assert(schema.isRight)
    assert(schema.toOption.get.isDefined)
    assertEquals(schema.toOption.get.get.columnNames.length, 4)
    assertEquals(schema.toOption.get.get.columnNames.map(_.toUpperCase).toSet, Set("ID", "NAME", "AGE", "EMAIL"))
  }
}
