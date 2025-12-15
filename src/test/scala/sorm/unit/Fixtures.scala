package sorm.unit

import sorm.annotation.{table, column, autoIncrement, pk, index}
import sorm.codec.{Decoder, FieldEncoder}
import sorm.schema.{TableDef, ColumnDef, IndexDef}
import sorm.ast.DataType

/**
 * 公共测试 fixtures
 *
 * 包含：
 * - 测试用 case class 定义
 * - 预定义的 TableDef
 * - 测试数据
 */
object Fixtures {

  // ========== 基础测试实体 ==========

  /** 完整注解的用户实体 */
  @table("USERS")
  case class User(
    @pk @autoIncrement @column("ID") id: Long,
    @column("NAME") name: String,
    @column("AGE") age: Int,
    @column("EMAIL") email: Option[String]
  ) derives Decoder, FieldEncoder

  /** 产品实体 */
  @table("PRODUCTS")
  case class Product(
    @pk @autoIncrement @column("ID") id: Long,
    @column("NAME") name: String,
    @column("PRICE") price: BigDecimal
  ) derives Decoder, FieldEncoder

  /** 订单实体（用于 JOIN 测试）*/
  @table("ORDERS")
  case class Order(
    @pk @autoIncrement @column("ID") id: Long,
    @column("USER_ID") userId: Long,
    @column("TOTAL") total: BigDecimal,
    @column("STATUS") status: String
  ) derives Decoder, FieldEncoder

  /** 带索引的实体 */
  @table("ARTICLES")
  case class Article(
    @pk @autoIncrement @column("ID") id: Long,
    @index @column("TITLE") title: String,
    @column("CONTENT") content: Option[String],
    @column("VIEWS") views: Int,
    @column("CREATED_AT") createdAt: java.time.Instant
  ) derives Decoder, FieldEncoder

  // ========== Migration 测试实体 ==========

  /** 无自增实体 */
  @table("NO_AI_TABLE")
  case class NoAutoIncrementEntity(
    @pk @column("ID") id: Long,
    @column("VALUE") value: String
  ) derives Decoder

  /** 无主键实体 */
  @table("NO_PK_TABLE")
  case class NoPrimaryKeyEntity(
    @index @column("FIELD1") field1: String,
    @column("FIELD2") field2: Int
  ) derives Decoder

  /** 各种数据类型实体 */
  @table("ALL_TYPES")
  case class AllTypesEntity(
    @pk @autoIncrement @column("ID") id: Long,
    @column("SHORT_VAL") shortVal: Short,
    @column("INT_VAL") intVal: Int,
    @column("LONG_VAL") longVal: Long,
    @column("FLOAT_VAL") floatVal: Float,
    @column("DOUBLE_VAL") doubleVal: Double,
    @column("DECIMAL_VAL") decimalVal: BigDecimal,
    @column("BOOL_VAL") boolVal: Boolean,
    @column("STRING_VAL") stringVal: String,
    @column("OPTIONAL_VAL") optionalVal: Option[String],
    @column("TIMESTAMP_VAL") timestampVal: java.time.Instant,
    @column("UUID_VAL") uuidVal: java.util.UUID,
    @column("BLOB_VAL") blobVal: Array[Byte]
  ) derives Decoder

  // ========== 预定义 TableDef ==========

  /** 用户表 TableDef */
  val userTableDef = TableDef(
    name = "USERS",
    columns = List(
      ColumnDef("ID", DataType.BigInt, nullable = false, autoIncrement = true),
      ColumnDef("NAME", DataType.Varchar(255), nullable = false),
      ColumnDef("AGE", DataType.Integer, nullable = false),
      ColumnDef("EMAIL", DataType.Varchar(255), nullable = true)
    ),
    primaryKey = Some(List("ID")),
    indexes = Nil
  )

  /** 带索引的表 TableDef */
  val indexedTableDef = TableDef(
    name = "INDEXED_TABLE",
    columns = List(
      ColumnDef("ID", DataType.BigInt, nullable = false, autoIncrement = true),
      ColumnDef("NAME", DataType.Varchar(255), nullable = false),
      ColumnDef("EMAIL", DataType.Varchar(255), nullable = true)
    ),
    primaryKey = Some(List("ID")),
    indexes = List(
      IndexDef("idx_email", List("EMAIL"), unique = true),
      IndexDef("idx_name", List("NAME"), unique = false)
    )
  )

  /** 无主键表 TableDef */
  val noPkTableDef = TableDef(
    name = "NO_PK_TABLE",
    columns = List(
      ColumnDef("FIELD1", DataType.Varchar(255), nullable = false),
      ColumnDef("FIELD2", DataType.Integer, nullable = false)
    ),
    primaryKey = None,
    indexes = List(IndexDef("idx_field1", List("FIELD1"), unique = false))
  )

  // ========== 测试数据 ==========

  val testUsers = List(
    User(1, "Alice", 25, Some("alice@example.com")),
    User(2, "Bob", 30, None),
    User(3, "Charlie", 17, Some("charlie@example.com"))
  )

  val testProducts = List(
    Product(1, "Widget", BigDecimal("99.99")),
    Product(2, "Gadget", BigDecimal("149.50")),
    Product(3, "Gizmo", BigDecimal("29.99"))
  )

  val testOrders = List(
    Order(1, 1, BigDecimal("100.00"), "completed"),
    Order(2, 1, BigDecimal("200.00"), "pending"),
    Order(3, 2, BigDecimal("150.00"), "completed")
  )
}
