package sorm.unit

import zio.*
import zio.test.*
import zio.test.Assertion.*
import zio.test.TestAspect
import sorm.query.Query
import sorm.ast.DataType
import javax.sql.DataSource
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
object SchemaReadSpec extends ZIOSpecDefault {

  val query = Query.h2

  val dataSourceLayer: ZLayer[Any, Nothing, DataSource] = ZLayer.succeed {
    val ds = new JdbcDataSource()
    ds.setURL("jdbc:h2:mem:schema_read_test;DB_CLOSE_DELAY=-1")
    ds.setUser("sa")
    ds.setPassword("")
    ds
  }

  def cleanAndCreateTable(tableName: String, ddl: String): ZIO[DataSource, Throwable, Unit] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          val stmt = conn.createStatement()
          stmt.execute(s"DROP TABLE IF EXISTS $tableName")
          stmt.execute(ddl)
          stmt.close()
        } finally conn.close()
      }
    }

  override def spec = suite("SchemaReadSpec")(
    // ========== 基础数据类型读取 ==========
    suite("DataType reading")(
      test("VARCHAR type") {
        for {
          _ <- cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col VARCHAR(100))")
          schema <- query.readTableSchema("TYPE_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("COL").exists(_.dataType match {
            case DataType.Varchar(_) => true // Length may vary due to JDBC metadata
            case _ => false
          })
        )
      },

      test("TEXT/CLOB type reads as Varchar or Text") {
        for {
          _ <- cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col CLOB)")
          schema <- query.readTableSchema("TYPE_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("COL").exists(col =>
            col.dataType == DataType.Text || col.dataType.isInstanceOf[DataType.Varchar]
          )
        )
      },

      test("INTEGER type") {
        for {
          _ <- cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col INTEGER)")
          schema <- query.readTableSchema("TYPE_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("COL").exists(_.dataType == DataType.Integer)
        )
      },

      test("BIGINT type") {
        for {
          _ <- cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col BIGINT)")
          schema <- query.readTableSchema("TYPE_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("COL").exists(_.dataType == DataType.BigInt)
        )
      },

      test("DECIMAL type with precision") {
        for {
          _ <- cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col DECIMAL(10, 2))")
          schema <- query.readTableSchema("TYPE_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("COL").exists(_.dataType match {
            case DataType.Decimal(p, s) => p == 10 && s == 2
            case _ => false
          })
        )
      },

      test("BOOLEAN type") {
        for {
          _ <- cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col BOOLEAN)")
          schema <- query.readTableSchema("TYPE_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("COL").exists(_.dataType == DataType.Boolean)
        )
      },

      test("DOUBLE type") {
        for {
          _ <- cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col DOUBLE)")
          schema <- query.readTableSchema("TYPE_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("COL").exists(_.dataType == DataType.Double)
        )
      },

      test("TIMESTAMP type") {
        for {
          _ <- cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col TIMESTAMP WITH TIME ZONE)")
          schema <- query.readTableSchema("TYPE_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("COL").exists(_.dataType == DataType.Timestamptz)
        )
      },

      test("UUID type") {
        for {
          _ <- cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col UUID)")
          schema <- query.readTableSchema("TYPE_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("COL").exists(_.dataType == DataType.Uuid)
        )
      },

      test("BINARY type") {
        for {
          _ <- cleanAndCreateTable("TYPE_TEST", "CREATE TABLE TYPE_TEST (col BINARY(16))")
          schema <- query.readTableSchema("TYPE_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("COL").exists(_.dataType == DataType.Bytea)
        )
      }
    ),

    // ========== 主键读取 ==========
    suite("Primary key reading")(
      test("single column primary key") {
        for {
          _ <- cleanAndCreateTable("PK_TEST", "CREATE TABLE PK_TEST (id BIGINT PRIMARY KEY, name VARCHAR(100))")
          schema <- query.readTableSchema("PK_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.primaryKey.exists(_.map(_.toUpperCase).contains("ID"))
        )
      },

      test("composite primary key") {
        for {
          _ <- cleanAndCreateTable("PK_TEST", "CREATE TABLE PK_TEST (part1 INT, part2 INT, PRIMARY KEY (part1, part2))")
          schema <- query.readTableSchema("PK_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.primaryKey.exists(pk => pk.length == 2)
        )
      },

      test("table without primary key") {
        for {
          _ <- cleanAndCreateTable("PK_TEST", "CREATE TABLE PK_TEST (col1 INT, col2 VARCHAR(100))")
          schema <- query.readTableSchema("PK_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.primaryKey.isEmpty || schema.get.primaryKey.exists(_.isEmpty)
        )
      }
    ),

    // ========== 自增读取 ==========
    suite("Auto-increment reading")(
      test("auto-increment column") {
        for {
          _ <- cleanAndCreateTable("AI_TEST", "CREATE TABLE AI_TEST (id BIGINT AUTO_INCREMENT PRIMARY KEY)")
          schema <- query.readTableSchema("AI_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("ID").exists(_.autoIncrement)
        )
      },

      test("non-auto-increment column") {
        for {
          _ <- cleanAndCreateTable("AI_TEST", "CREATE TABLE AI_TEST (id BIGINT PRIMARY KEY)")
          schema <- query.readTableSchema("AI_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("ID").exists(!_.autoIncrement)
        )
      }
    ),

    // ========== 可空性读取 ==========
    suite("Nullability reading")(
      test("NOT NULL column") {
        for {
          _ <- cleanAndCreateTable("NULL_TEST", "CREATE TABLE NULL_TEST (col VARCHAR(100) NOT NULL)")
          schema <- query.readTableSchema("NULL_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("COL").exists(!_.nullable)
        )
      },

      test("nullable column (default)") {
        for {
          _ <- cleanAndCreateTable("NULL_TEST", "CREATE TABLE NULL_TEST (col VARCHAR(100))")
          schema <- query.readTableSchema("NULL_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.column("COL").exists(_.nullable)
        )
      }
    ),

    // ========== 索引读取 ==========
    suite("Index reading")(
      test("simple index") {
        for {
          _ <- cleanAndCreateTable("IDX_TEST",
            """CREATE TABLE IDX_TEST (id BIGINT, name VARCHAR(100));
               CREATE INDEX idx_name ON IDX_TEST (name)""")
          schema <- query.readTableSchema("IDX_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.indexes.exists(_.name.toUpperCase == "IDX_NAME")
        )
      },

      test("unique index") {
        for {
          _ <- cleanAndCreateTable("IDX_TEST",
            """CREATE TABLE IDX_TEST (id BIGINT, email VARCHAR(100));
               CREATE UNIQUE INDEX idx_email ON IDX_TEST (email)""")
          schema <- query.readTableSchema("IDX_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.indexes.exists(idx => idx.name.toUpperCase == "IDX_EMAIL" && idx.unique)
        )
      },

      test("composite index") {
        for {
          _ <- cleanAndCreateTable("IDX_TEST",
            """CREATE TABLE IDX_TEST (col1 INT, col2 INT);
               CREATE INDEX idx_composite ON IDX_TEST (col1, col2)""")
          schema <- query.readTableSchema("IDX_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.indexes.exists(idx => idx.columns.length == 2)
        )
      }
    ),

    // ========== 表不存在 ==========
    suite("Non-existent table")(
      test("returns None for non-existent table") {
        for {
          schema <- query.readTableSchema("NON_EXISTENT_TABLE_XYZ123")
        } yield assertTrue(schema.isEmpty)
      }
    ),

    // ========== 列名读取 ==========
    suite("Column names")(
      test("all column names are read") {
        for {
          _ <- cleanAndCreateTable("COL_TEST",
            "CREATE TABLE COL_TEST (id BIGINT, name VARCHAR(100), age INT, email VARCHAR(200))")
          schema <- query.readTableSchema("COL_TEST")
        } yield assertTrue(
          schema.isDefined,
          schema.get.columnNames.length == 4,
          schema.get.columnNames.map(_.toUpperCase).toSet == Set("ID", "NAME", "AGE", "EMAIL")
        )
      }
    )
  ).provide(dataSourceLayer) @@ TestAspect.sequential
}
