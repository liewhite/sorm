package sorm.unit

import munit.FunSuite
import sorm.query.Query
import sorm.annotation.{table, column, pk, autoIncrement, index}
import sorm.codec.Decoder
import sorm.ast.DataType

/**
 * Case Class 派生 TableDef 单元测试
 *
 * 测试模块: 从 case class 派生 TableDef (通过 createTableDDL/preview)
 * 测试原则: 每种注解/类型映射独立测试
 *
 * 测试维度:
 * 1. @table 注解 - 表名派生
 * 2. @column 注解 - 列名派生
 * 3. @pk 注解 - 主键派生
 * 4. @autoIncrement 注解 - 自增派生
 * 5. @index 注解 - 索引派生
 * 6. Scala 类型到 DataType 映射
 * 7. Option 类型到 nullable 映射
 */
class SchemaDeriveSpec extends FunSuite {

  val query = Query.h2

  // ========== @table 注解测试 ==========

  test("@table annotation - explicit table name") {
    @table("CUSTOM_TABLE")
    case class Entity(@pk @column("ID") id: Long) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("CUSTOM_TABLE"))
  }

  test("@table annotation - without @table uses snake_case of class name") {
    case class MyEntity(@pk @column("ID") id: Long) derives Decoder

    val ddl = query.createTableDDL[MyEntity]
    assert(ddl.toUpperCase.contains("MY_ENTITY"))
  }

  // ========== @column 注解测试 ==========

  test("@column annotation - explicit column name") {
    @table("T1")
    case class Entity(@pk @column("CUSTOM_ID") id: Long) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("CUSTOM_ID"))
  }

  test("@column annotation - without @column uses snake_case of field name") {
    @table("T2")
    case class Entity(@pk myField: Long) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("MY_FIELD"))
  }

  // ========== @pk 注解测试 ==========

  test("@pk annotation - single primary key") {
    @table("PK_TEST")
    case class Entity(@pk @column("ID") id: Long) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("PRIMARY KEY"))
  }

  test("@pk annotation - without @pk has no PRIMARY KEY") {
    @table("NO_PK_TEST")
    case class Entity(@column("ID") id: Long, @column("NAME") name: String) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(!ddl.toUpperCase.contains("PRIMARY KEY"))
  }

  // ========== @autoIncrement 注解测试 ==========

  test("@autoIncrement annotation - auto-increment column") {
    @table("AI_TEST")
    case class Entity(@pk @autoIncrement @column("ID") id: Long) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("AUTO_INCREMENT"))
  }

  test("@autoIncrement annotation - without @autoIncrement has no AUTO_INCREMENT") {
    @table("NO_AI_TEST")
    case class Entity(@pk @column("ID") id: Long) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(!ddl.toUpperCase.contains("AUTO_INCREMENT"))
  }

  // ========== Scala 类型到 DataType 映射 ==========

  test("Scala type to DataType mapping - Long -> BIGINT") {
    @table("TYPE_TEST")
    case class Entity(@pk @column("COL") col: Long) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("BIGINT"))
  }

  test("Scala type to DataType mapping - Int -> INTEGER") {
    @table("TYPE_TEST")
    case class Entity(@pk @column("ID") id: Long, @column("COL") col: Int) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("INTEGER"))
  }

  test("Scala type to DataType mapping - String -> VARCHAR") {
    @table("TYPE_TEST")
    case class Entity(@pk @column("ID") id: Long, @column("COL") col: String) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("VARCHAR"))
  }

  test("Scala type to DataType mapping - BigDecimal -> DECIMAL") {
    @table("TYPE_TEST")
    case class Entity(@pk @column("ID") id: Long, @column("COL") col: BigDecimal) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("DECIMAL"))
  }

  test("Scala type to DataType mapping - Boolean -> BOOLEAN") {
    @table("TYPE_TEST")
    case class Entity(@pk @column("ID") id: Long, @column("COL") col: Boolean) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("BOOLEAN"))
  }

  test("Scala type to DataType mapping - Double -> DOUBLE") {
    @table("TYPE_TEST")
    case class Entity(@pk @column("ID") id: Long, @column("COL") col: Double) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("DOUBLE"))
  }

  test("Scala type to DataType mapping - Float -> DOUBLE (promoted)") {
    @table("TYPE_TEST")
    case class Entity(@pk @column("ID") id: Long, @column("COL") col: Float) derives Decoder

    val ddl = query.createTableDDL[Entity]
    // Float may be promoted to DOUBLE or remain as REAL/FLOAT
    assert(
      ddl.toUpperCase.contains("DOUBLE") ||
      ddl.toUpperCase.contains("REAL") ||
      ddl.toUpperCase.contains("FLOAT")
    )
  }

  test("Scala type to DataType mapping - Instant -> TIMESTAMP") {
    @table("TYPE_TEST")
    case class Entity(
      @pk @column("ID") id: Long,
      @column("COL") col: java.time.Instant
    ) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("TIMESTAMP"))
  }

  test("Scala type to DataType mapping - UUID -> UUID") {
    @table("TYPE_TEST")
    case class Entity(
      @pk @column("ID") id: Long,
      @column("COL") col: java.util.UUID
    ) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("UUID"))
  }

  test("Scala type to DataType mapping - Array[Byte] -> BINARY/BLOB") {
    @table("TYPE_TEST")
    case class Entity(
      @pk @column("ID") id: Long,
      @column("COL") col: Array[Byte]
    ) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(
      ddl.toUpperCase.contains("BINARY") ||
      ddl.toUpperCase.contains("BLOB") ||
      ddl.toUpperCase.contains("BYTEA")
    )
  }

  // ========== Option 类型到 nullable 映射 ==========

  test("Option type to nullable mapping - Option[T] is nullable (no NOT NULL constraint)") {
    @table("NULL_TEST")
    case class Entity(
      @pk @column("ID") id: Long,
      @column("OPT_COL") optCol: Option[String]
    ) derives Decoder

    val ddl = query.createTableDDL[Entity]
    // Option 字段不应该有 NOT NULL
    // OPT_COL 行不应该包含 "NOT NULL"
    val lines = ddl.split("\n").map(_.trim)
    val optColLine = lines.find(_.contains("OPT_COL"))
    assert(optColLine.isDefined)
    assert(!optColLine.get.toUpperCase.contains("NOT NULL"))
  }

  test("Option type to nullable mapping - non-Option type is NOT NULL") {
    @table("NOT_NULL_TEST")
    case class Entity(
      @pk @column("ID") id: Long,
      @column("REQ_COL") reqCol: String
    ) derives Decoder

    val ddl = query.createTableDDL[Entity]
    // 非 Option 字段应该有 NOT NULL
    assert(ddl.toUpperCase.contains("NOT NULL"))
  }

  // ========== 多字段实体测试 ==========

  test("Multi-field entity - all columns are generated") {
    @table("MULTI_TEST")
    case class Entity(
      @pk @autoIncrement @column("ID") id: Long,
      @column("NAME") name: String,
      @column("AGE") age: Int,
      @column("EMAIL") email: Option[String]
    ) derives Decoder

    val ddl = query.createTableDDL[Entity]
    assert(ddl.toUpperCase.contains("ID"))
    assert(ddl.toUpperCase.contains("NAME"))
    assert(ddl.toUpperCase.contains("AGE"))
    assert(ddl.toUpperCase.contains("EMAIL"))
    assert(ddl.toUpperCase.contains("PRIMARY KEY"))
    assert(ddl.toUpperCase.contains("AUTO_INCREMENT"))
  }

  // ========== preview 方法测试 ==========

  test("preview method - returns DDL list") {
    @table("PREVIEW_TEST")
    case class Entity(@pk @column("ID") id: Long) derives Decoder

    val ddls = query.preview[Entity]
    assert(ddls.nonEmpty)
    assert(ddls.head.toUpperCase.contains("CREATE TABLE"))
  }
}
