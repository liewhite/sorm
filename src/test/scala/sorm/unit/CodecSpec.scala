package sorm.unit

import zio.*
import zio.test.*
import zio.test.Assertion.*
import zio.test.TestAspect
import sorm.codec.{Decoder, Encoder, FieldEncoder}
import sorm.ast.SqlParam
import sorm.ast.SqlParam.*
import java.sql.{Connection, ResultSet, Statement}
import java.time.{Instant, LocalDate, LocalDateTime, LocalTime, OffsetDateTime, ZonedDateTime, ZoneOffset, ZoneId}
import java.util.UUID
import javax.sql.DataSource
import org.h2.jdbcx.JdbcDataSource
import scala.util.Using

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

  // 创建数据源并初始化数据库的组合层
  val dataSourceLayer: ZLayer[Any, Nothing, DataSource] = ZLayer.fromZIO {
    ZIO.succeed {
      val ds = new JdbcDataSource()
      ds.setURL("jdbc:h2:mem:codectest;DB_CLOSE_DELAY=-1")
      ds.setUser("sa")
      ds.setPassword("")
      // 初始化数据库
      Using.resource(ds.getConnection()) { conn =>
        Using.resource(conn.createStatement()) { stmt =>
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
              offset_datetime_val TIMESTAMP WITH TIME ZONE,
              zoned_datetime_val TIMESTAMP WITH TIME ZONE,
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
              local_time_val, local_datetime_val, offset_datetime_val, zoned_datetime_val,
              big_int_val, optional_val
            ) VALUES (
              42, 9876543210, 'hello', 123.45678901,
              100, 50, 3.14, 2.718281828, true,
              '550e8400-e29b-41d4-a716-446655440000', X'0102030405060708090A0B0C0D0E0F10',
              '2024-06-15 14:30:00', '2024-06-15', '14:30:00',
              '2024-06-15 14:30:00', '2024-06-15 14:30:00+08:00', '2024-06-15 14:30:00+08:00',
              12345678901234567890, 'some value'
            )
          """)
          // 插入一行包含 NULL 的测试数据
          stmt.execute("INSERT INTO codec_test (int_val) VALUES (0)")
        }
      }
      ds
    }
  }

  def withQuery[A](sql: String)(f: ResultSet => A): ZIO[DataSource, Throwable, A] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        Using.Manager { use =>
          val conn = use(ds.getConnection())
          val stmt = use(conn.createStatement())
          val rs = use(stmt.executeQuery(sql))
          rs.next()
          f(rs)
        }.get
      }
    }

  def withConnection[A](f: Connection => A): ZIO[DataSource, Throwable, A] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        Using.resource(ds.getConnection())(f)
      }
    }

  override def spec = suite("CodecSpec")(
    // ========== Decoder 测试 ==========
    suite("Decoder")(
      test("Int") {
        withQuery("SELECT int_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[Int].decode(rs, 0)
          assertTrue(value == 42)
        }
      },

      test("Long") {
        withQuery("SELECT long_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[Long].decode(rs, 0)
          assertTrue(value == 9876543210L)
        }
      },

      test("String") {
        withQuery("SELECT string_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[String].decode(rs, 0)
          assertTrue(value == "hello")
        }
      },

      test("BigDecimal") {
        withQuery("SELECT decimal_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[BigDecimal].decode(rs, 0)
          assertTrue(value == BigDecimal("123.45678901"))
        }
      },

      test("Short") {
        withQuery("SELECT short_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[Short].decode(rs, 0)
          assertTrue(value == 100.toShort)
        }
      },

      test("Byte") {
        withQuery("SELECT byte_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[Byte].decode(rs, 0)
          assertTrue(value == 50.toByte)
        }
      },

      test("Float") {
        withQuery("SELECT float_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[Float].decode(rs, 0)
          assertTrue(math.abs(value - 3.14f) < 0.01f)
        }
      },

      test("Double") {
        withQuery("SELECT double_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[Double].decode(rs, 0)
          assertTrue(math.abs(value - 2.718281828) < 0.0001)
        }
      },

      test("Boolean") {
        withQuery("SELECT bool_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[Boolean].decode(rs, 0)
          assertTrue(value == true)
        }
      },

      test("UUID") {
        withQuery("SELECT uuid_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[UUID].decode(rs, 0)
          assertTrue(value == UUID.fromString("550e8400-e29b-41d4-a716-446655440000"))
        }
      },

      test("Array[Byte]") {
        withQuery("SELECT bytes_val FROM codec_test WHERE int_val = 42") { rs =>
          val result = Decoder[Array[Byte]].decode(rs, 0)
          assertTrue(result.length == 16, result(0) == 1.toByte)
        }
      },

      test("Instant") {
        withQuery("SELECT instant_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[Instant].decode(rs, 0)
          assertTrue(value != null)
        }
      },

      test("LocalDate") {
        withQuery("SELECT local_date_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[LocalDate].decode(rs, 0)
          assertTrue(value == LocalDate.of(2024, 6, 15))
        }
      },

      test("LocalTime") {
        withQuery("SELECT local_time_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[LocalTime].decode(rs, 0)
          assertTrue(value == LocalTime.of(14, 30, 0))
        }
      },

      test("LocalDateTime") {
        withQuery("SELECT local_datetime_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[LocalDateTime].decode(rs, 0)
          assertTrue(value == LocalDateTime.of(2024, 6, 15, 14, 30, 0))
        }
      },

      test("BigInt") {
        withQuery("SELECT big_int_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[BigInt].decode(rs, 0)
          assertTrue(value == BigInt("12345678901234567890"))
        }
      },

      test("OffsetDateTime") {
        withQuery("SELECT offset_datetime_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[OffsetDateTime].decode(rs, 0)
          assertTrue(value != null)
        }
      },

      test("ZonedDateTime") {
        withQuery("SELECT zoned_datetime_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[ZonedDateTime].decode(rs, 0)
          assertTrue(value != null)
        }
      },

      test("Option[String] - Some") {
        withQuery("SELECT optional_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[Option[String]].decode(rs, 0)
          assertTrue(value == Some("some value"))
        }
      },

      test("Option[String] - None") {
        withQuery("SELECT optional_val FROM codec_test WHERE int_val = 0") { rs =>
          val value = Decoder[Option[String]].decode(rs, 0)
          assertTrue(value.isEmpty)
        }
      },

      test("Tuple2") {
        withQuery("SELECT string_val, int_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[(String, Int)].decode(rs, 0)
          assertTrue(value == ("hello", 42))
        }
      },

      test("Tuple3") {
        withQuery("SELECT string_val, int_val, bool_val FROM codec_test WHERE int_val = 42") { rs =>
          val value = Decoder[(String, Int, Boolean)].decode(rs, 0)
          assertTrue(value == ("hello", 42, true))
        }
      },

      test("case class") {
        case class TestRow(intVal: Int, stringVal: String) derives Decoder
        withQuery("SELECT int_val, string_val FROM codec_test WHERE int_val = 42") { rs =>
          val result = Decoder[TestRow].decode(rs, 0)
          val (intVal, stringVal) = (result.intVal, result.stringVal)
          assertTrue(intVal == 42, stringVal == "hello")
        }
      },

      test("Decoder arity") {
        case class FourFields(a: Int, b: String, c: Long, d: Boolean) derives Decoder
        val arity = Decoder[FourFields].arity
        assertTrue(arity == 4)
      }
    ),

    // ========== Encoder (PreparedStatement) 测试 ==========
    suite("Encoder.encode")(
      test("Int") {
        withConnection { conn =>
          Using.Manager { use =>
            val ps = use(conn.prepareStatement("INSERT INTO codec_test (int_val) VALUES (?)"))
            Encoder[Int].encode(ps, 1, 999)
            ps.executeUpdate()
            val stmt = use(conn.createStatement())
            val rs = use(stmt.executeQuery("SELECT int_val FROM codec_test WHERE int_val = 999"))
            rs.next()
            val value = rs.getInt(1)
            assertTrue(value == 999)
          }.get
        }
      },

      test("Long") {
        withConnection { conn =>
          Using.Manager { use =>
            val ps = use(conn.prepareStatement("INSERT INTO codec_test (long_val) VALUES (?)"))
            Encoder[Long].encode(ps, 1, 888888888888L)
            ps.executeUpdate()
            val stmt = use(conn.createStatement())
            val rs = use(stmt.executeQuery("SELECT long_val FROM codec_test WHERE long_val = 888888888888"))
            rs.next()
            val value = rs.getLong(1)
            assertTrue(value == 888888888888L)
          }.get
        }
      },

      test("String") {
        withConnection { conn =>
          Using.Manager { use =>
            val ps = use(conn.prepareStatement("INSERT INTO codec_test (string_val) VALUES (?)"))
            Encoder[String].encode(ps, 1, "test_string")
            ps.executeUpdate()
            val stmt = use(conn.createStatement())
            val rs = use(stmt.executeQuery("SELECT string_val FROM codec_test WHERE string_val = 'test_string'"))
            rs.next()
            val value = rs.getString(1)
            assertTrue(value == "test_string")
          }.get
        }
      },

      test("BigDecimal") {
        withConnection { conn =>
          Using.Manager { use =>
            val ps = use(conn.prepareStatement("INSERT INTO codec_test (decimal_val) VALUES (?)"))
            Encoder[BigDecimal].encode(ps, 1, BigDecimal("999.12345678"))
            ps.executeUpdate()
            val stmt = use(conn.createStatement())
            val rs = use(stmt.executeQuery("SELECT decimal_val FROM codec_test ORDER BY id DESC LIMIT 1"))
            rs.next()
            val value = rs.getBigDecimal(1)
            assertTrue(value.compareTo(new java.math.BigDecimal("999.12345678")) == 0)
          }.get
        }
      },

      test("Boolean") {
        withConnection { conn =>
          Using.Manager { use =>
            val ps = use(conn.prepareStatement("INSERT INTO codec_test (bool_val) VALUES (?)"))
            Encoder[Boolean].encode(ps, 1, false)
            ps.executeUpdate()
            val stmt = use(conn.createStatement())
            val rs = use(stmt.executeQuery("SELECT bool_val FROM codec_test ORDER BY id DESC LIMIT 1"))
            rs.next()
            val value = rs.getBoolean(1)
            assertTrue(value == false)
          }.get
        }
      },

      test("Option Some") {
        withConnection { conn =>
          Using.Manager { use =>
            val ps = use(conn.prepareStatement("INSERT INTO codec_test (optional_val) VALUES (?)"))
            Encoder[Option[String]].encode(ps, 1, Some("optional_value"))
            ps.executeUpdate()
            val stmt = use(conn.createStatement())
            val rs = use(stmt.executeQuery("SELECT optional_val FROM codec_test WHERE optional_val = 'optional_value'"))
            rs.next()
            val value = rs.getString(1)
            assertTrue(value == "optional_value")
          }.get
        }
      },

      test("Option None") {
        withConnection { conn =>
          Using.Manager { use =>
            val ps = use(conn.prepareStatement("INSERT INTO codec_test (optional_val, int_val) VALUES (?, 777)"))
            Encoder[Option[String]].encode(ps, 1, None)
            ps.executeUpdate()
            val stmt = use(conn.createStatement())
            val rs = use(stmt.executeQuery("SELECT optional_val FROM codec_test WHERE int_val = 777"))
            rs.next()
            val value = rs.getString(1)
            assertTrue(value == null)
          }.get
        }
      },

      test("UUID") {
        withConnection { conn =>
          Using.Manager { use =>
            val uuid = UUID.fromString("12345678-1234-1234-1234-123456789abc")
            val ps = use(conn.prepareStatement("INSERT INTO codec_test (uuid_val) VALUES (?)"))
            Encoder[UUID].encode(ps, 1, uuid)
            ps.executeUpdate()
            val stmt = use(conn.createStatement())
            val rs = use(stmt.executeQuery("SELECT uuid_val FROM codec_test ORDER BY id DESC LIMIT 1"))
            rs.next()
            val value = rs.getString(1)
            assertTrue(value == "12345678-1234-1234-1234-123456789abc")
          }.get
        }
      },

      test("Instant") {
        withConnection { conn =>
          Using.Manager { use =>
            val instant = Instant.parse("2025-01-15T10:30:45Z")
            val ps = use(conn.prepareStatement("INSERT INTO codec_test (instant_val) VALUES (?)"))
            Encoder[Instant].encode(ps, 1, instant)
            ps.executeUpdate()
            val stmt = use(conn.createStatement())
            val rs = use(stmt.executeQuery("SELECT instant_val FROM codec_test ORDER BY id DESC LIMIT 1"))
            rs.next()
            val value = rs.getTimestamp(1).toInstant
            assertTrue(value == instant)
          }.get
        }
      },

      test("OffsetDateTime") {
        withConnection { conn =>
          Using.Manager { use =>
            val odt = OffsetDateTime.of(2025, 1, 15, 10, 30, 45, 0, ZoneOffset.ofHours(8))
            val ps = use(conn.prepareStatement("INSERT INTO codec_test (offset_datetime_val) VALUES (?)"))
            Encoder[OffsetDateTime].encode(ps, 1, odt)
            ps.executeUpdate()
            val stmt = use(conn.createStatement())
            val rs = use(stmt.executeQuery("SELECT offset_datetime_val FROM codec_test ORDER BY id DESC LIMIT 1"))
            rs.next()
            val value = rs.getObject(1, classOf[OffsetDateTime])
            assertTrue(value != null)
          }.get
        }
      },

      test("ZonedDateTime") {
        withConnection { conn =>
          Using.Manager { use =>
            val zdt = ZonedDateTime.of(2025, 1, 15, 10, 30, 45, 0, ZoneId.of("Asia/Shanghai"))
            val ps = use(conn.prepareStatement("INSERT INTO codec_test (zoned_datetime_val) VALUES (?)"))
            Encoder[ZonedDateTime].encode(ps, 1, zdt)
            ps.executeUpdate()
            val stmt = use(conn.createStatement())
            val rs = use(stmt.executeQuery("SELECT zoned_datetime_val FROM codec_test ORDER BY id DESC LIMIT 1"))
            rs.next()
            val value = rs.getObject(1, classOf[OffsetDateTime])
            assertTrue(value != null)
          }.get
        }
      }
    ),

    // ========== Encoder.toParam 测试 (纯函数，无数据库依赖) ==========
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
      },

      test("OffsetDateTime -> OffsetDateTimeP") {
        val odt = OffsetDateTime.of(2025, 1, 15, 10, 30, 45, 0, ZoneOffset.ofHours(8))
        assertTrue(Encoder[OffsetDateTime].toParam(odt) == OffsetDateTimeP(odt))
      },

      test("ZonedDateTime -> OffsetDateTimeP") {
        val zdt = ZonedDateTime.of(2025, 1, 15, 10, 30, 45, 0, ZoneId.of("Asia/Shanghai"))
        assertTrue(Encoder[ZonedDateTime].toParam(zdt) == OffsetDateTimeP(zdt.toOffsetDateTime))
      }
    ),

    // ========== FieldEncoder 测试 (纯函数，无数据库依赖) ==========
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
  ).provideShared(dataSourceLayer) @@ TestAspect.sequential
}
