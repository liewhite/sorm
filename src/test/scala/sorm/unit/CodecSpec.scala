package sorm.unit

import zio.*
import zio.test.*
import zio.test.Assertion.*
import zio.test.TestAspect
import sorm.codec.{Decoder, Encoder, FieldEncoder}
import sorm.ast.SqlParam
import sorm.ast.SqlParam.*
import java.sql.{Connection, DriverManager}
import java.time.{Instant, LocalDate, LocalDateTime, LocalTime}
import java.util.UUID

/**
 * Codec 单元测试
 *
 * 测试模块: codec (Decoder/Encoder/FieldEncoder)
 * 测试原则: 每种类型独立测试，不做组合测试
 *
 * 测试维度:
 * 1. Decoder: ResultSet -> Scala 类型 (15 种基础类型)
 * 2. Encoder: Scala 类型 -> PreparedStatement (15 种基础类型)
 * 3. Encoder.toParam: Scala 类型 -> SqlParam (用于 AST)
 * 4. FieldEncoder: case class -> 字段列表
 */
object CodecSpec extends ZIOSpecDefault {

  import scala.compiletime.uninitialized

  private var globalConnection: Connection = uninitialized

  def getConnection(): Connection = {
    if globalConnection == null || globalConnection.isClosed then
      Class.forName("org.h2.Driver")
      globalConnection = DriverManager.getConnection("jdbc:h2:mem:codectest;DB_CLOSE_DELAY=-1", "sa", "")
      initDb(globalConnection)
    globalConnection
  }

  def withConnection[A](f: Connection => A): ZIO[Any, Throwable, A] =
    ZIO.attemptBlocking { f(getConnection()) }

  def initDb(conn: Connection): Unit = {
    val stmt = conn.createStatement()
    stmt.execute("""
      CREATE TABLE IF NOT EXISTS codec_test (
        id BIGINT AUTO_INCREMENT PRIMARY KEY,
        int_val INT,
        long_val BIGINT,
        string_val VARCHAR(255),
        decimal_val DECIMAL(20, 8),
        short_val SMALLINT,
        byte_val TINYINT,
        float_val REAL,
        double_val DOUBLE,
        bool_val BOOLEAN,
        uuid_val UUID,
        bytes_val BINARY(16),
        instant_val TIMESTAMP,
        local_date_val DATE,
        local_time_val TIME,
        local_datetime_val TIMESTAMP,
        big_int_val DECIMAL(38, 0),
        optional_val VARCHAR(255)
      )
    """)
    stmt.execute("DELETE FROM codec_test")
    // 插入一行完整测试数据
    stmt.execute("""
      INSERT INTO codec_test (
        int_val, long_val, string_val, decimal_val,
        short_val, byte_val, float_val, double_val, bool_val,
        uuid_val, bytes_val, instant_val, local_date_val,
        local_time_val, local_datetime_val, big_int_val, optional_val
      ) VALUES (
        42, 9876543210, 'hello', 123.45678901,
        100, 50, 3.14, 2.718281828, true,
        '550e8400-e29b-41d4-a716-446655440000', X'0102030405060708090A0B0C0D0E0F10',
        '2024-06-15 14:30:00', '2024-06-15', '14:30:00',
        '2024-06-15 14:30:00', 12345678901234567890, 'some value'
      )
    """)
    // 插入一行包含 NULL 的测试数据
    stmt.execute("INSERT INTO codec_test (int_val) VALUES (0)")
    stmt.close()
  }

  override def spec = suite("CodecSpec")(
    // ========== Decoder 测试 ==========
    suite("Decoder")(
      test("Int") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT int_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[Int].decode(rs, 0) == 42)
        }
      },

      test("Long") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT long_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[Long].decode(rs, 0) == 9876543210L)
        }
      },

      test("String") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT string_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[String].decode(rs, 0) == "hello")
        }
      },

      test("BigDecimal") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT decimal_val FROM codec_test WHERE int_val = 42")
          rs.next()
          val result = Decoder[BigDecimal].decode(rs, 0)
          assertTrue(result == BigDecimal("123.45678901"))
        }
      },

      test("Short") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT short_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[Short].decode(rs, 0) == 100.toShort)
        }
      },

      test("Byte") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT byte_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[Byte].decode(rs, 0) == 50.toByte)
        }
      },

      test("Float") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT float_val FROM codec_test WHERE int_val = 42")
          rs.next()
          val result = Decoder[Float].decode(rs, 0)
          assertTrue(math.abs(result - 3.14f) < 0.01f)
        }
      },

      test("Double") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT double_val FROM codec_test WHERE int_val = 42")
          rs.next()
          val result = Decoder[Double].decode(rs, 0)
          assertTrue(math.abs(result - 2.718281828) < 0.0001)
        }
      },

      test("Boolean") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT bool_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[Boolean].decode(rs, 0) == true)
        }
      },

      test("UUID") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT uuid_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[UUID].decode(rs, 0) == UUID.fromString("550e8400-e29b-41d4-a716-446655440000"))
        }
      },

      test("Array[Byte]") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT bytes_val FROM codec_test WHERE int_val = 42")
          rs.next()
          val result = Decoder[Array[Byte]].decode(rs, 0)
          assertTrue(result.length == 16, result(0) == 1.toByte)
        }
      },

      test("Instant") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT instant_val FROM codec_test WHERE int_val = 42")
          rs.next()
          val result = Decoder[Instant].decode(rs, 0)
          assertTrue(result != null)
        }
      },

      test("LocalDate") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT local_date_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[LocalDate].decode(rs, 0) == LocalDate.of(2024, 6, 15))
        }
      },

      test("LocalTime") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT local_time_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[LocalTime].decode(rs, 0) == LocalTime.of(14, 30, 0))
        }
      },

      test("LocalDateTime") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT local_datetime_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[LocalDateTime].decode(rs, 0) == LocalDateTime.of(2024, 6, 15, 14, 30, 0))
        }
      },

      test("BigInt") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT big_int_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[BigInt].decode(rs, 0) == BigInt("12345678901234567890"))
        }
      },

      test("Option[String] - Some") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT optional_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[Option[String]].decode(rs, 0) == Some("some value"))
        }
      },

      test("Option[String] - None") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT optional_val FROM codec_test WHERE int_val = 0")
          rs.next()
          assertTrue(Decoder[Option[String]].decode(rs, 0).isEmpty)
        }
      },

      test("Tuple2") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT string_val, int_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[(String, Int)].decode(rs, 0) == ("hello", 42))
        }
      },

      test("Tuple3") {
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT string_val, int_val, bool_val FROM codec_test WHERE int_val = 42")
          rs.next()
          assertTrue(Decoder[(String, Int, Boolean)].decode(rs, 0) == ("hello", 42, true))
        }
      },

      test("case class") {
        case class TestRow(intVal: Int, stringVal: String) derives Decoder
        withConnection { conn =>
          val rs = conn.createStatement().executeQuery("SELECT int_val, string_val FROM codec_test WHERE int_val = 42")
          rs.next()
          val result = Decoder[TestRow].decode(rs, 0)
          assertTrue(result.intVal == 42, result.stringVal == "hello")
        }
      },

      test("Decoder arity") {
        case class FourFields(a: Int, b: String, c: Long, d: Boolean) derives Decoder
        assertTrue(Decoder[FourFields].arity == 4)
      }
    ),

    // ========== Encoder (PreparedStatement) 测试 ==========
    suite("Encoder.encode")(
      test("Int") {
        withConnection { conn =>
          val ps = conn.prepareStatement("INSERT INTO codec_test (int_val) VALUES (?)")
          Encoder[Int].encode(ps, 1, 999)
          ps.executeUpdate()
          val rs = conn.createStatement().executeQuery("SELECT int_val FROM codec_test WHERE int_val = 999")
          rs.next()
          assertTrue(rs.getInt(1) == 999)
        }
      },

      test("Long") {
        withConnection { conn =>
          val ps = conn.prepareStatement("INSERT INTO codec_test (long_val) VALUES (?)")
          Encoder[Long].encode(ps, 1, 888888888888L)
          ps.executeUpdate()
          val rs = conn.createStatement().executeQuery("SELECT long_val FROM codec_test WHERE long_val = 888888888888")
          rs.next()
          assertTrue(rs.getLong(1) == 888888888888L)
        }
      },

      test("String") {
        withConnection { conn =>
          val ps = conn.prepareStatement("INSERT INTO codec_test (string_val) VALUES (?)")
          Encoder[String].encode(ps, 1, "test_string")
          ps.executeUpdate()
          val rs = conn.createStatement().executeQuery("SELECT string_val FROM codec_test WHERE string_val = 'test_string'")
          rs.next()
          assertTrue(rs.getString(1) == "test_string")
        }
      },

      test("BigDecimal") {
        withConnection { conn =>
          val ps = conn.prepareStatement("INSERT INTO codec_test (decimal_val) VALUES (?)")
          Encoder[BigDecimal].encode(ps, 1, BigDecimal("999.12345678"))
          ps.executeUpdate()
          val rs = conn.createStatement().executeQuery("SELECT decimal_val FROM codec_test ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(rs.getBigDecimal(1).compareTo(new java.math.BigDecimal("999.12345678")) == 0)
        }
      },

      test("Boolean") {
        withConnection { conn =>
          val ps = conn.prepareStatement("INSERT INTO codec_test (bool_val) VALUES (?)")
          Encoder[Boolean].encode(ps, 1, false)
          ps.executeUpdate()
          val rs = conn.createStatement().executeQuery("SELECT bool_val FROM codec_test ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(rs.getBoolean(1) == false)
        }
      },

      test("Option Some") {
        withConnection { conn =>
          val ps = conn.prepareStatement("INSERT INTO codec_test (optional_val) VALUES (?)")
          Encoder[Option[String]].encode(ps, 1, Some("optional_value"))
          ps.executeUpdate()
          val rs = conn.createStatement().executeQuery("SELECT optional_val FROM codec_test WHERE optional_val = 'optional_value'")
          rs.next()
          assertTrue(rs.getString(1) == "optional_value")
        }
      },

      test("Option None") {
        withConnection { conn =>
          val ps = conn.prepareStatement("INSERT INTO codec_test (optional_val, int_val) VALUES (?, 777)")
          Encoder[Option[String]].encode(ps, 1, None)
          ps.executeUpdate()
          val rs = conn.createStatement().executeQuery("SELECT optional_val FROM codec_test WHERE int_val = 777")
          rs.next()
          assertTrue(rs.getString(1) == null)
        }
      },

      test("UUID") {
        withConnection { conn =>
          val uuid = UUID.fromString("12345678-1234-1234-1234-123456789abc")
          val ps = conn.prepareStatement("INSERT INTO codec_test (uuid_val) VALUES (?)")
          Encoder[UUID].encode(ps, 1, uuid)
          ps.executeUpdate()
          val rs = conn.createStatement().executeQuery("SELECT uuid_val FROM codec_test ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(rs.getString(1) == "12345678-1234-1234-1234-123456789abc")
        }
      },

      test("Instant") {
        withConnection { conn =>
          val instant = Instant.parse("2025-01-15T10:30:45Z")
          val ps = conn.prepareStatement("INSERT INTO codec_test (instant_val) VALUES (?)")
          Encoder[Instant].encode(ps, 1, instant)
          ps.executeUpdate()
          val rs = conn.createStatement().executeQuery("SELECT instant_val FROM codec_test ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(rs.getTimestamp(1).toInstant == instant)
        }
      }
    ),

    // ========== Encoder.toParam 测试 ==========
    suite("Encoder.toParam")(
      test("Int -> IntP") {
        assertTrue(Encoder[Int].toParam(42) == IntP(42))
      },

      test("Long -> LongP") {
        assertTrue(Encoder[Long].toParam(123456789L) == LongP(123456789L))
      },

      test("String -> StringP") {
        assertTrue(Encoder[String].toParam("hello") == StringP("hello"))
      },

      test("null String -> NullP") {
        assertTrue(Encoder[String].toParam(null) == NullP)
      },

      test("Boolean true -> BooleanP(true)") {
        assertTrue(Encoder[Boolean].toParam(true) == BooleanP(true))
      },

      test("Boolean false -> BooleanP(false)") {
        assertTrue(Encoder[Boolean].toParam(false) == BooleanP(false))
      },

      test("Option Some -> inner param") {
        assertTrue(Encoder[Option[Int]].toParam(Some(42)) == IntP(42))
      },

      test("Option None -> NullP") {
        assertTrue(Encoder[Option[Int]].toParam(None) == NullP)
      },

      test("BigDecimal -> BigDecimalP") {
        val bd = BigDecimal("123.45")
        assertTrue(Encoder[BigDecimal].toParam(bd) == BigDecimalP(bd.bigDecimal))
      }
    ),

    // ========== FieldEncoder 测试 ==========
    suite("FieldEncoder")(
      test("extract fields from case class") {
        case class TestEntity(id: Long, name: String, age: Int) derives FieldEncoder
        val entity = TestEntity(1L, "Alice", 25)
        val fields = FieldEncoder[TestEntity].fields(entity)
        assertTrue(
          fields.length == 3,
          fields.contains(("id", LongP(1L))),
          fields.contains(("name", StringP("Alice"))),
          fields.contains(("age", IntP(25)))
        )
      },

      test("extract fields with Option None") {
        case class TestEntity(id: Long, email: Option[String]) derives FieldEncoder
        val entity = TestEntity(1L, None)
        val fields = FieldEncoder[TestEntity].fields(entity)
        assertTrue(fields.exists { case ("email", v) => v == NullP; case _ => false })
      },

      test("extract fields with Option Some") {
        case class TestEntity(id: Long, email: Option[String]) derives FieldEncoder
        val entity = TestEntity(1L, Some("test@example.com"))
        val fields = FieldEncoder[TestEntity].fields(entity)
        assertTrue(fields.exists { case ("email", v) => v == StringP("test@example.com"); case _ => false })
      }
    )
  ) @@ TestAspect.sequential
}
