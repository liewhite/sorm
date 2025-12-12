package sorm

import zio.*
import zio.test.*
import zio.test.Assertion.*
import zio.test.TestAspect
import javax.sql.DataSource
import org.h2.jdbcx.JdbcDataSource
import java.sql.Connection

// Import annotations and codecs
import sorm.annotation.{table, column, autoIncrement, pk, index}
import sorm.codec.Decoder
import sorm.dsl.*
import sorm.schema.{SchemaDiff, TableDef, ColumnDef}
import sorm.ast.DataType
import sorm.dialect.H2Dialect

// ========== Test Entities for Migration ==========

/** Entity with all annotations */
@table("MIG_TEST_FULL")
case class FullEntity(
  @pk @autoIncrement @column("ID") id: Long,
  @index @column("NAME") name: String,
  @column("DESCRIPTION") description: Option[String]
) derives Decoder

/** Entity without auto-increment */
@table("MIG_TEST_NO_AI")
case class NoAutoIncrementEntity(
  @pk @column("ID") id: Long,
  @column("VALUE") value: String
) derives Decoder

/** Entity without primary key */
@table("MIG_TEST_NO_PK")
case class NoPrimaryKeyEntity(
  @index @column("FIELD1") field1: String,
  @column("FIELD2") field2: Int
) derives Decoder

/** Entity with composite primary key (not supported yet, but test for future) */
// @table("MIG_TEST_COMPOSITE")
// case class CompositeKeyEntity(
//   @pk @column("PART1") part1: String,
//   @pk @column("PART2") part2: Int,
//   @column("DATA") data: String
// ) derives Decoder

/** Entity with various SQL types */
@table("MIG_TEST_TYPES")
case class VariousTypesEntity(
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
  @column("DATE_VAL") dateVal: java.time.LocalDate,
  @column("TIME_VAL") timeVal: java.time.LocalTime,
  @column("TIMESTAMP_VAL") timestampVal: java.time.LocalDateTime,
  @column("UUID_VAL") uuidVal: java.util.UUID,
  @column("BLOB_VAL") blobVal: Array[Byte]
) derives Decoder

/** Entity simulating the User inconsistency problem - id without @autoIncrement */
@table("MIG_TEST_INCONSISTENT")
case class InconsistentEntity(
  @column("ID") id: Long,  // Missing @autoIncrement
  @column("NAME") name: String
) derives Decoder

object MigrationSpec extends ZIOSpecDefault {

  // Create Query Builder for H2
  val query = Query.h2

  // H2 DataSource layer
  val dataSourceLayer: ZLayer[Any, Nothing, DataSource] = ZLayer.succeed {
    val ds = new JdbcDataSource()
    ds.setURL("jdbc:h2:mem:migration_test;DB_CLOSE_DELAY=-1")
    ds.setUser("sa")
    ds.setPassword("")
    ds
  }

  // Clean database before each test
  def cleanDb: ZIO[DataSource, Throwable, Unit] = ZIO.serviceWithZIO[DataSource] { ds =>
    ZIO.attemptBlocking {
      val conn = ds.getConnection()
      try {
        val stmt = conn.createStatement()
        // Drop all test tables
        Seq(
          "MIG_TEST_FULL",
          "MIG_TEST_NO_AI",
          "MIG_TEST_NO_PK",
          "MIG_TEST_TYPES",
          "MIG_TEST_INCONSISTENT"
        ).foreach { table =>
          stmt.execute(s"DROP TABLE IF EXISTS $table")
        }
        stmt.close()
      } finally {
        conn.close()
      }
    }
  }

  override def spec = suite("MigrationSpec")(
    // ========== Basic DDL Generation Tests ==========
    test("createTableDDL should generate correct CREATE TABLE for FullEntity") {
      val ddl = query.createTableDDL[FullEntity]
      assertTrue(
        ddl.toUpperCase.contains("CREATE TABLE"),
        ddl.toUpperCase.contains("MIG_TEST_FULL"),
        ddl.toUpperCase.contains("ID"),
        ddl.toUpperCase.contains("NAME"),
        ddl.toUpperCase.contains("DESCRIPTION"),
        ddl.toUpperCase.contains("AUTO_INCREMENT"),
        ddl.toUpperCase.contains("PRIMARY KEY")
        // Note: Index generation is currently not being tested as it might not be implemented
      )
    },

    test("createTableDDL should not include AUTO_INCREMENT for non-auto-increment entity") {
      val ddl = query.createTableDDL[NoAutoIncrementEntity]
      assertTrue(
        ddl.toUpperCase.contains("CREATE TABLE"),
        ddl.toUpperCase.contains("MIG_TEST_NO_AI"),
        ddl.toUpperCase.contains("PRIMARY KEY"),
        !ddl.toUpperCase.contains("AUTO_INCREMENT")
      )
    },

    test("createTableDDL should not include PRIMARY KEY for entity without @pk") {
      val ddl = query.createTableDDL[NoPrimaryKeyEntity]
      assertTrue(
        ddl.toUpperCase.contains("CREATE TABLE"),
        ddl.toUpperCase.contains("MIG_TEST_NO_PK"),
        !ddl.toUpperCase.contains("PRIMARY KEY")
        // Note: Index generation is currently not being tested
      )
    },

    test("createTableDDL should handle various SQL types correctly") {
      val ddl = query.createTableDDL[VariousTypesEntity]
      // Check for type mappings (简化后的 DataType)
      // Short/Int → Integer, Date/Time/Timestamp → Timestamptz
      assertTrue(
        ddl.toUpperCase.contains("BIGINT"),
        ddl.toUpperCase.contains("INTEGER") || ddl.toUpperCase.contains("INT"),  // Short/Int → Integer
        ddl.toUpperCase.contains("DOUBLE"),  // Float/Double → Double
        ddl.toUpperCase.contains("DECIMAL"),
        ddl.toUpperCase.contains("BOOLEAN") || ddl.toUpperCase.contains("TINYINT(1)"),
        ddl.toUpperCase.contains("VARCHAR"),
        ddl.toUpperCase.contains("TIMESTAMP"),  // Date/Time/Timestamp → Timestamptz
        ddl.toUpperCase.contains("UUID") || ddl.toUpperCase.contains("CHAR(36)"),
        ddl.toUpperCase.contains("BLOB") || ddl.toUpperCase.contains("BYTEA") || ddl.toUpperCase.contains("BINARY")
      )
    },

    // ========== Migration Execution Tests ==========
    test("migrate should create table if not exists") {
      for {
        _ <- cleanDb
        result <- query.migrate[FullEntity]
        schema <- query.readTableSchema("MIG_TEST_FULL")
      } yield assertTrue(
        result.success,
        result.diffs.nonEmpty,
        schema.isDefined,
        schema.get.columnNames.map(_.toUpperCase).contains("ID"),
        schema.get.columnNames.map(_.toUpperCase).contains("NAME"),
        schema.get.columnNames.map(_.toUpperCase).contains("DESCRIPTION"),
        schema.get.primaryKey.exists(_.map(_.toUpperCase).contains("ID"))
      )
    },

    test("migrate should be idempotent (no changes on second run)") {
      for {
        _ <- cleanDb
        result1 <- query.migrate[FullEntity]
        result2 <- query.migrate[FullEntity]
      } yield assertTrue(
        result1.success,
        result1.diffs.nonEmpty,
        result2.success,
        result2.diffs.isEmpty  // No changes on second run
      )
    },

    test("migrate should handle entity without auto-increment correctly") {
      for {
        _ <- cleanDb
        result <- query.migrate[NoAutoIncrementEntity]
        schema <- query.readTableSchema("MIG_TEST_NO_AI")
      } yield assertTrue(
        result.success,
        schema.isDefined,
        schema.get.column("ID").exists(col => !col.autoIncrement && col.nullable == false)
      )
    },

    test("migrate should handle entity without primary key correctly") {
      for {
        _ <- cleanDb
        result <- query.migrate[NoPrimaryKeyEntity]
        schema <- query.readTableSchema("MIG_TEST_NO_PK")
      } yield assertTrue(
        result.success,
        schema.isDefined,
        schema.get.primaryKey.isEmpty
      )
    },

    // ========== Schema Reading and Comparison Tests ==========
    test("readTableSchema should return None for non-existing table") {
      for {
        _ <- cleanDb
        schema <- query.readTableSchema("NON_EXISTING_TABLE_XYZ")
      } yield assertTrue(schema.isEmpty)
    },

    test("readTableSchema should return correct column information") {
      for {
        _ <- cleanDb
        _ <- query.migrate[FullEntity]
        schema <- query.readTableSchema("MIG_TEST_FULL")
        idCol = schema.flatMap(_.column("ID"))
        nameCol = schema.flatMap(_.column("NAME"))
        descCol = schema.flatMap(_.column("DESCRIPTION"))
      } yield assertTrue(
        schema.isDefined,
        idCol.exists(_.autoIncrement),
        idCol.exists(!_.nullable),
        nameCol.exists(!_.nullable),
        descCol.exists(_.nullable)  // Option[String] should be nullable
      )
    },

    test("preview should return DDL statements without executing") {
      val ddls = query.preview[FullEntity]
      assertTrue(
        ddls.nonEmpty,
        ddls.exists(_.toUpperCase.contains("CREATE TABLE")),
        ddls.exists(_.toUpperCase.contains("MIG_TEST_FULL"))
      )
    },

    // ========== Edge Case Tests ==========
    test("executeDDL should execute custom DDL statements") {
      for {
        _ <- cleanDb
        _ <- query.executeDDL(List("CREATE TABLE CUSTOM_TABLE (ID BIGINT PRIMARY KEY, NAME VARCHAR(255))"))
        schema <- query.readTableSchema("CUSTOM_TABLE")
      } yield assertTrue(
        schema.isDefined,
        schema.get.columnNames.map(_.toUpperCase).contains("ID"),
        schema.get.columnNames.map(_.toUpperCase).contains("NAME")
      )
    },

    test("SchemaDiff.compare should detect missing table") {
      val expected = TableDef(
        "TEST_COMPARE_TABLE",
        List(ColumnDef("ID", DataType.BigInt, false, autoIncrement = true)),
        Some(List("ID")),
        List.empty
      )
      val diffs = SchemaDiff.compare(expected, None, H2Dialect)
      assertTrue(
        diffs.length == 1,
        diffs.head.isInstanceOf[SchemaDiff.CreateTable]
      )
    },

    test("SchemaDiff.compare should detect new column to add") {
      val expected = TableDef(
        "TEST_TABLE",
        List(
          ColumnDef("ID", DataType.BigInt, false, autoIncrement = true),
          ColumnDef("NEW_COL", DataType.Varchar(255), true)
        ),
        Some(List("ID")),
        List.empty
      )
      val actual = Some(TableDef(
        "TEST_TABLE",
        List(ColumnDef("ID", DataType.BigInt, false, autoIncrement = true)),
        Some(List("ID")),
        List.empty
      ))
      val diffs = SchemaDiff.compare(expected, actual, H2Dialect)
      assertTrue(
        diffs.length == 1,
        diffs.head.isInstanceOf[SchemaDiff.AddColumn]
      )
    },

    // ========== Inconsistency Detection Tests ==========
    test("createTableDDL for entity without @autoIncrement should not contain AUTO_INCREMENT") {
      val ddl = query.createTableDDL[InconsistentEntity]
      assertTrue(
        ddl.toUpperCase.contains("CREATE TABLE"),
        ddl.toUpperCase.contains("MIG_TEST_INCONSISTENT"),
        ddl.toUpperCase.contains("ID"),
        ddl.toUpperCase.contains("NAME"),
        !ddl.toUpperCase.contains("AUTO_INCREMENT"),
        !ddl.toUpperCase.contains("PRIMARY KEY")  // No @pk annotation
      )
    },

    test("migrate should detect inconsistency when table has auto-increment but entity doesn't") {
      for {
        _ <- cleanDb
        // Manually create table with AUTO_INCREMENT (simulating the User problem)
        _ <- query.executeDDL(List(
          """CREATE TABLE MIG_TEST_INCONSISTENT (
            |  ID BIGINT AUTO_INCREMENT PRIMARY KEY,
            |  NAME VARCHAR(255) NOT NULL
            |)""".stripMargin
        ))
        // Run migration - should detect difference and fix it
        result <- query.migrate[InconsistentEntity]
        // Read actual schema after migration
        schema <- query.readTableSchema("MIG_TEST_INCONSISTENT")
      } yield assertTrue(
        // Migration should succeed and report differences
        result.success,
        result.diffs.nonEmpty,  // Should detect and fix inconsistencies
        // Table should now match entity definition (no auto-increment, no primary key)
        schema.isDefined,
        !schema.get.column("ID").exists(_.autoIncrement),  // auto-increment removed
        schema.get.primaryKey.isEmpty  // primary key removed
      )
    },

    test("SchemaDiff should detect auto-increment mismatch") {
      // Expected: no auto-increment (from InconsistentEntity)
      val expected = TableDef(
        "MIG_TEST_INCONSISTENT",
        List(
          ColumnDef("ID", DataType.BigInt, false, autoIncrement = false),
          ColumnDef("NAME", DataType.Varchar(255), false)
        ),
        None,  // No primary key
        List.empty
      )
      // Actual: with auto-increment (simulating manually created table)
      val actual = Some(TableDef(
        "MIG_TEST_INCONSISTENT",
        List(
          ColumnDef("ID", DataType.BigInt, false, autoIncrement = true),
          ColumnDef("NAME", DataType.Varchar(255), false)
        ),
        Some(List("ID")),  // Has primary key
        List.empty
      ))
      val diffs = SchemaDiff.compare(expected, actual, H2Dialect)
      // Should detect both primary key removal and auto-increment change
      assertTrue(
        diffs.nonEmpty,
        // Should contain DropPrimaryKey (expected has no PK, actual has PK)
        diffs.exists {
          case _: SchemaDiff.DropPrimaryKey => true
          case _ => false
        },
        // Should contain AlterColumn for auto-increment change
        diffs.exists {
          case SchemaDiff.AlterColumn(_, column) => column.name == "ID"
          case _ => false
        }
      )
    }

    // TODO: Add more tests for:
    // - Type change detection
    // - Nullability change detection
    // - Index addition/removal
    // - Primary key changes
    // - Error handling (invalid DDL, etc.)
  ).provide(dataSourceLayer) @@ TestAspect.sequential
}