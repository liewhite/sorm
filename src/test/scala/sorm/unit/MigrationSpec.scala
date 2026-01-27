package sorm.unit

import munit.FunSuite
import sorm.query.Query
import sorm.connection.PoolConfig
import sorm.dialect.H2Dialect
import sorm.annotation.{table, column, pk, autoIncrement, index}
import sorm.codec.Decoder
import sorm.schema.SchemaDiff

/**
 * Migration 执行单元测试
 *
 * 测试模块: diff 应用到数据库 (migrate)
 * 测试原则: 每种迁移类型独立测试
 *
 * 测试维度:
 * 1. migrate - 创建新表
 * 2. migrate - 幂等性（第二次无变化）
 * 3. migrate - 添加列
 * 4. migrate - 添加索引
 * 5. migrate - 主键变化
 * 6. executeDDL - 执行自定义 DDL
 */
class MigrationSpec extends FunSuite {

  import scala.compiletime.uninitialized

  // 测试实体定义
  @table("MIG_BASIC")
  case class BasicEntity(
    @pk @autoIncrement @column("ID") id: Long,
    @column("NAME") name: String
  ) derives Decoder

  @table("MIG_INDEXED")
  case class IndexedEntity(
    @pk @autoIncrement @column("ID") id: Long,
    @index @column("EMAIL") email: String
  ) derives Decoder

  @table("MIG_NO_PK")
  case class NoPkEntity(
    @column("FIELD1") field1: String,
    @column("FIELD2") field2: Int
  ) derives Decoder

  @table("MIG_NO_AI")
  case class NoAiEntity(
    @pk @column("ID") id: Long,
    @column("VALUE") value: String
  ) derives Decoder

  var query: Query[H2Dialect.type] = uninitialized

  override def beforeAll(): Unit = {
    query = Query.h2InMemory("migration_test")
  }

  override def afterAll(): Unit = {
    query.close()
  }

  def cleanTable(tableName: String): Unit = {
    query.executeDDL(List(s"DROP TABLE IF EXISTS $tableName"))
  }

  def cleanIndex(indexName: String): Unit = {
    query.executeDDL(List(s"DROP INDEX IF EXISTS $indexName"))
  }

  // ========== migrate 创建新表 ==========

  test("migrate - creates table if not exists") {
    cleanTable("MIG_BASIC")
    val result = query.migrate[BasicEntity]
    assert(result.isRight)
    val migResult = result.toOption.get
    assert(migResult.success)
    assert(migResult.diffs.nonEmpty)

    val schema = query.readTableSchema("MIG_BASIC")
    assert(schema.isRight && schema.toOption.get.isDefined)
    val tableDef = schema.toOption.get.get
    assert(tableDef.columnNames.map(_.toUpperCase).contains("ID"))
    assert(tableDef.columnNames.map(_.toUpperCase).contains("NAME"))
  }

  test("migrate - creates table with primary key") {
    cleanTable("MIG_BASIC")
    query.migrate[BasicEntity]
    val schema = query.readTableSchema("MIG_BASIC")
    assert(schema.isRight)
    val tableDef = schema.toOption.get.get
    assert(tableDef.primaryKey.exists(_.map(_.toUpperCase).contains("ID")))
  }

  test("migrate - creates table with auto-increment") {
    cleanTable("MIG_BASIC")
    query.migrate[BasicEntity]
    val schema = query.readTableSchema("MIG_BASIC")
    assert(schema.isRight)
    val tableDef = schema.toOption.get.get
    assert(tableDef.column("ID").exists(_.autoIncrement))
  }

  test("migrate - creates table with index") {
    cleanTable("MIG_INDEXED")
    query.migrate[IndexedEntity]
    val schema = query.readTableSchema("MIG_INDEXED")
    assert(schema.isRight && schema.toOption.get.isDefined)
    val tableDef = schema.toOption.get.get
    assert(tableDef.indexes.exists(_.columns.map(_.toUpperCase).contains("EMAIL")))
  }

  test("migrate - creates table without primary key") {
    cleanTable("MIG_NO_PK")
    query.migrate[NoPkEntity]
    val schema = query.readTableSchema("MIG_NO_PK")
    assert(schema.isRight && schema.toOption.get.isDefined)
    val tableDef = schema.toOption.get.get
    assert(tableDef.primaryKey.isEmpty || tableDef.primaryKey.exists(_.isEmpty))
  }

  test("migrate - creates table without auto-increment") {
    cleanTable("MIG_NO_AI")
    query.migrate[NoAiEntity]
    val schema = query.readTableSchema("MIG_NO_AI")
    assert(schema.isRight && schema.toOption.get.isDefined)
    val tableDef = schema.toOption.get.get
    assert(tableDef.column("ID").exists(!_.autoIncrement))
  }

  // ========== migrate 幂等性 ==========

  test("migrate - second migration has no changes") {
    cleanTable("MIG_BASIC")
    val result1 = query.migrate[BasicEntity]
    val result2 = query.migrate[BasicEntity]
    assert(result1.isRight && result1.toOption.get.success)
    assert(result1.toOption.get.diffs.nonEmpty)
    assert(result2.isRight && result2.toOption.get.success)
    assert(result2.toOption.get.diffs.isEmpty)
  }

  // ========== executeDDL ==========

  test("executeDDL - executes custom DDL") {
    cleanTable("CUSTOM_DDL_TABLE")
    val result = query.executeDDL(List(
      "CREATE TABLE CUSTOM_DDL_TABLE (id BIGINT PRIMARY KEY, name VARCHAR(100))"
    ))
    assert(result.isRight)
    val schema = query.readTableSchema("CUSTOM_DDL_TABLE")
    assert(schema.isRight && schema.toOption.get.isDefined)
    val tableDef = schema.toOption.get.get
    assert(tableDef.columnNames.map(_.toUpperCase).contains("ID"))
    assert(tableDef.columnNames.map(_.toUpperCase).contains("NAME"))
  }

  test("executeDDL - executes multiple DDL statements") {
    cleanTable("MULTI_DDL_1")
    cleanTable("MULTI_DDL_2")
    val result = query.executeDDL(List(
      "CREATE TABLE MULTI_DDL_1 (id BIGINT)",
      "CREATE TABLE MULTI_DDL_2 (id BIGINT)"
    ))
    assert(result.isRight)
    val schema1 = query.readTableSchema("MULTI_DDL_1")
    val schema2 = query.readTableSchema("MULTI_DDL_2")
    assert(schema1.isRight && schema1.toOption.get.isDefined)
    assert(schema2.isRight && schema2.toOption.get.isDefined)
  }

  // ========== MigrationResult ==========

  test("MigrationResult - success is true when no errors") {
    cleanTable("MIG_BASIC")
    val result = query.migrate[BasicEntity]
    assert(result.isRight && result.toOption.get.success)
  }

  test("MigrationResult - diffs contains CreateTable for new table") {
    cleanTable("MIG_BASIC")
    val result = query.migrate[BasicEntity]
    assert(result.isRight)
    assert(result.toOption.get.diffs.exists(_.isInstanceOf[SchemaDiff.CreateTable]))
  }

  test("MigrationResult - diffs is empty when no changes needed") {
    cleanTable("MIG_BASIC")
    query.migrate[BasicEntity]
    val result = query.migrate[BasicEntity]
    assert(result.isRight)
    assert(result.toOption.get.diffs.isEmpty)
  }

  // ========== 增量迁移 - 添加列 ==========

  test("incremental migration - adds new column to existing table") {
    @table("MIG_ADD_COL")
    case class AddColV1(
      @pk @autoIncrement @column("ID") id: Long,
      @column("NAME") name: String
    ) derives Decoder

    @table("MIG_ADD_COL")
    case class AddColV2(
      @pk @autoIncrement @column("ID") id: Long,
      @column("NAME") name: String,
      @column("AGE") age: Option[Int]
    ) derives Decoder

    cleanTable("MIG_ADD_COL")
    // 第一次迁移 - 创建表
    val result1 = query.migrate[AddColV1]
    val schema1 = query.readTableSchema("MIG_ADD_COL")
    // 第二次迁移 - 添加列
    val result2 = query.migrate[AddColV2]
    val schema2 = query.readTableSchema("MIG_ADD_COL")

    assert(result1.isRight && result1.toOption.get.success)
    assertEquals(schema1.toOption.get.get.columnNames.length, 2)
    assert(result2.isRight && result2.toOption.get.success)
    assert(result2.toOption.get.diffs.exists(_.isInstanceOf[SchemaDiff.AddColumn]))
    assert(schema2.toOption.get.get.columnNames.map(_.toUpperCase).contains("AGE"))
    assertEquals(schema2.toOption.get.get.columnNames.length, 3)
  }

  // ========== 增量迁移 - 添加索引 ==========

  test("incremental migration - adds new index to existing table") {
    @table("MIG_ADD_IDX")
    case class AddIdxV1(
      @pk @autoIncrement @column("ID") id: Long,
      @column("USERNAME") username: String
    ) derives Decoder

    @table("MIG_ADD_IDX")
    case class AddIdxV2(
      @pk @autoIncrement @column("ID") id: Long,
      @index @column("USERNAME") username: String
    ) derives Decoder

    cleanIndex("idx_USERNAME")
    cleanTable("MIG_ADD_IDX")
    // 第一次迁移 - 创建表
    val result1 = query.migrate[AddIdxV1]
    val schema1 = query.readTableSchema("MIG_ADD_IDX")
    // 第二次迁移 - 添加索引
    val result2 = query.migrate[AddIdxV2]
    val schema2 = query.readTableSchema("MIG_ADD_IDX")

    assert(result1.isRight && result1.toOption.get.success)
    assert(schema1.toOption.get.get.indexes.isEmpty)
    assert(result2.isRight && result2.toOption.get.success)
    assert(result2.toOption.get.diffs.exists(_.isInstanceOf[SchemaDiff.AddIndex]))
    assert(schema2.toOption.get.get.indexes.exists(_.columns.map(_.toUpperCase).contains("USERNAME")))
  }

  // ========== 增量迁移 - 修改列 ==========

  test("incremental migration - alters column nullability") {
    @table("MIG_ALTER_COL")
    case class AlterColV1(
      @pk @autoIncrement @column("ID") id: Long,
      @column("EMAIL") email: String
    ) derives Decoder

    @table("MIG_ALTER_COL")
    case class AlterColV2(
      @pk @autoIncrement @column("ID") id: Long,
      @column("EMAIL") email: Option[String]
    ) derives Decoder

    cleanTable("MIG_ALTER_COL")
    // 第一次迁移 - 创建表
    val result1 = query.migrate[AlterColV1]
    val schema1 = query.readTableSchema("MIG_ALTER_COL")
    // 第二次迁移 - 修改列
    val result2 = query.migrate[AlterColV2]
    val schema2 = query.readTableSchema("MIG_ALTER_COL")

    assert(result1.isRight && result1.toOption.get.success)
    assert(schema1.toOption.get.get.column("EMAIL").exists(!_.nullable))
    assert(result2.isRight && result2.toOption.get.success)
    assert(result2.toOption.get.diffs.exists(_.isInstanceOf[SchemaDiff.AlterColumn]))
    assert(schema2.toOption.get.get.column("EMAIL").exists(_.nullable))
  }

  // ========== 迁移错误处理 ==========

  test("migration error handling - returns failure on invalid DDL") {
    val result = query.executeDDL(List("INVALID SQL STATEMENT"))
    assert(result.isLeft)
  }
}
