package sorm.unit

import zio.test.*
import zio.test.Assertion.*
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
object SchemaDeriveSpec extends ZIOSpecDefault {

  val query = Query.h2

  override def spec = suite("SchemaDeriveSpec")(
    // ========== @table 注解测试 ==========
    suite("@table annotation")(
      test("explicit table name") {
        @table("CUSTOM_TABLE")
        case class Entity(@pk @column("ID") id: Long) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(ddl.toUpperCase.contains("CUSTOM_TABLE"))
      },

      test("without @table uses snake_case of class name") {
        case class MyEntity(@pk @column("ID") id: Long) derives Decoder

        val ddl = query.createTableDDL[MyEntity]
        assertTrue(ddl.toUpperCase.contains("MY_ENTITY"))
      }
    ),

    // ========== @column 注解测试 ==========
    suite("@column annotation")(
      test("explicit column name") {
        @table("T1")
        case class Entity(@pk @column("CUSTOM_ID") id: Long) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(ddl.toUpperCase.contains("CUSTOM_ID"))
      },

      test("without @column uses snake_case of field name") {
        @table("T2")
        case class Entity(@pk myField: Long) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(ddl.toUpperCase.contains("MY_FIELD"))
      }
    ),

    // ========== @pk 注解测试 ==========
    suite("@pk annotation")(
      test("single primary key") {
        @table("PK_TEST")
        case class Entity(@pk @column("ID") id: Long) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(ddl.toUpperCase.contains("PRIMARY KEY"))
      },

      test("without @pk has no PRIMARY KEY") {
        @table("NO_PK_TEST")
        case class Entity(@column("ID") id: Long, @column("NAME") name: String) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(!ddl.toUpperCase.contains("PRIMARY KEY"))
      }
    ),

    // ========== @autoIncrement 注解测试 ==========
    suite("@autoIncrement annotation")(
      test("auto-increment column") {
        @table("AI_TEST")
        case class Entity(@pk @autoIncrement @column("ID") id: Long) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(ddl.toUpperCase.contains("AUTO_INCREMENT"))
      },

      test("without @autoIncrement has no AUTO_INCREMENT") {
        @table("NO_AI_TEST")
        case class Entity(@pk @column("ID") id: Long) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(!ddl.toUpperCase.contains("AUTO_INCREMENT"))
      }
    ),

    // ========== Scala 类型到 DataType 映射 ==========
    suite("Scala type to DataType mapping")(
      test("Long -> BIGINT") {
        @table("TYPE_TEST")
        case class Entity(@pk @column("COL") col: Long) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(ddl.toUpperCase.contains("BIGINT"))
      },

      test("Int -> INTEGER") {
        @table("TYPE_TEST")
        case class Entity(@pk @column("ID") id: Long, @column("COL") col: Int) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(ddl.toUpperCase.contains("INTEGER"))
      },

      test("String -> VARCHAR") {
        @table("TYPE_TEST")
        case class Entity(@pk @column("ID") id: Long, @column("COL") col: String) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(ddl.toUpperCase.contains("VARCHAR"))
      },

      test("BigDecimal -> DECIMAL") {
        @table("TYPE_TEST")
        case class Entity(@pk @column("ID") id: Long, @column("COL") col: BigDecimal) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(ddl.toUpperCase.contains("DECIMAL"))
      },

      test("Boolean -> BOOLEAN") {
        @table("TYPE_TEST")
        case class Entity(@pk @column("ID") id: Long, @column("COL") col: Boolean) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(ddl.toUpperCase.contains("BOOLEAN"))
      },

      test("Double -> DOUBLE") {
        @table("TYPE_TEST")
        case class Entity(@pk @column("ID") id: Long, @column("COL") col: Double) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(ddl.toUpperCase.contains("DOUBLE"))
      },

      test("Float -> DOUBLE (promoted)") {
        @table("TYPE_TEST")
        case class Entity(@pk @column("ID") id: Long, @column("COL") col: Float) derives Decoder

        val ddl = query.createTableDDL[Entity]
        // Float may be promoted to DOUBLE or remain as REAL/FLOAT
        assertTrue(
          ddl.toUpperCase.contains("DOUBLE") ||
          ddl.toUpperCase.contains("REAL") ||
          ddl.toUpperCase.contains("FLOAT")
        )
      },

      test("Instant -> TIMESTAMP") {
        @table("TYPE_TEST")
        case class Entity(
          @pk @column("ID") id: Long,
          @column("COL") col: java.time.Instant
        ) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(ddl.toUpperCase.contains("TIMESTAMP"))
      },

      test("UUID -> UUID") {
        @table("TYPE_TEST")
        case class Entity(
          @pk @column("ID") id: Long,
          @column("COL") col: java.util.UUID
        ) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(ddl.toUpperCase.contains("UUID"))
      },

      test("Array[Byte] -> BINARY/BLOB") {
        @table("TYPE_TEST")
        case class Entity(
          @pk @column("ID") id: Long,
          @column("COL") col: Array[Byte]
        ) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(
          ddl.toUpperCase.contains("BINARY") ||
          ddl.toUpperCase.contains("BLOB") ||
          ddl.toUpperCase.contains("BYTEA")
        )
      }
    ),

    // ========== Option 类型到 nullable 映射 ==========
    suite("Option type to nullable mapping")(
      test("Option[T] is nullable (no NOT NULL constraint)") {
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
        assertTrue(
          optColLine.isDefined,
          !optColLine.get.toUpperCase.contains("NOT NULL")
        )
      },

      test("non-Option type is NOT NULL") {
        @table("NOT_NULL_TEST")
        case class Entity(
          @pk @column("ID") id: Long,
          @column("REQ_COL") reqCol: String
        ) derives Decoder

        val ddl = query.createTableDDL[Entity]
        // 非 Option 字段应该有 NOT NULL
        assertTrue(ddl.toUpperCase.contains("NOT NULL"))
      }
    ),

    // ========== 多字段实体测试 ==========
    suite("Multi-field entity")(
      test("all columns are generated") {
        @table("MULTI_TEST")
        case class Entity(
          @pk @autoIncrement @column("ID") id: Long,
          @column("NAME") name: String,
          @column("AGE") age: Int,
          @column("EMAIL") email: Option[String]
        ) derives Decoder

        val ddl = query.createTableDDL[Entity]
        assertTrue(
          ddl.toUpperCase.contains("ID"),
          ddl.toUpperCase.contains("NAME"),
          ddl.toUpperCase.contains("AGE"),
          ddl.toUpperCase.contains("EMAIL"),
          ddl.toUpperCase.contains("PRIMARY KEY"),
          ddl.toUpperCase.contains("AUTO_INCREMENT")
        )
      }
    ),

    // ========== preview 方法测试 ==========
    suite("preview method")(
      test("returns DDL list") {
        @table("PREVIEW_TEST")
        case class Entity(@pk @column("ID") id: Long) derives Decoder

        val ddls = query.preview[Entity]
        assertTrue(
          ddls.nonEmpty,
          ddls.head.toUpperCase.contains("CREATE TABLE")
        )
      }
    )
  )
}
