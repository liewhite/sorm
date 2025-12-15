package sorm.unit

import zio.*
import zio.test.*
import zio.test.Assertion.*
import zio.test.TestAspect
import sorm.codec.{Decoder, Encoder, FieldEncoder}
import java.sql.{Connection, DriverManager, ResultSet}
import java.time.{Instant, LocalDate, LocalDateTime, LocalTime, OffsetDateTime, ZonedDateTime}
import java.util.UUID

// 测试用 case class
case class TestUser(
  id: Long,
  name: String,
  age: Int,
  email: Option[String]
) derives Decoder, FieldEncoder

case class TestProduct(
  id: Long,
  name: String,
  price: BigDecimal,
  createdAt: Instant
) derives Decoder, FieldEncoder

object CodecSpec extends ZIOSpecDefault {

  import scala.compiletime.uninitialized

  // 全局连接，保持打开直到测试完成
  private var globalConnection: Connection = uninitialized

  def getConnection(): Connection = {
    if globalConnection == null || globalConnection.isClosed then
      Class.forName("org.h2.Driver")
      globalConnection = DriverManager.getConnection("jdbc:h2:mem:codectest;DB_CLOSE_DELAY=-1", "sa", "")
    globalConnection
  }

  // H2 内存数据库连接
  def withConnection[A](f: Connection => A): ZIO[Any, Throwable, A] =
    ZIO.attemptBlocking {
      f(getConnection())
    }

  // 初始化测试表
  def initDb(conn: Connection): Unit = {
    val stmt = conn.createStatement()
    stmt.execute("""
      CREATE TABLE IF NOT EXISTS test_users (
        id BIGINT AUTO_INCREMENT PRIMARY KEY,
        name VARCHAR(255) NOT NULL,
        age INT NOT NULL,
        email VARCHAR(255)
      )
    """)
    stmt.execute("""
      CREATE TABLE IF NOT EXISTS test_products (
        id BIGINT AUTO_INCREMENT PRIMARY KEY,
        name VARCHAR(255) NOT NULL,
        price DECIMAL(10, 2) NOT NULL,
        created_at TIMESTAMP NOT NULL
      )
    """)
    // 扩展类型测试表
    stmt.execute("""
      CREATE TABLE IF NOT EXISTS test_all_types (
        id BIGINT AUTO_INCREMENT PRIMARY KEY,
        short_val SMALLINT,
        byte_val TINYINT,
        float_val REAL,
        double_val DOUBLE,
        bool_val BOOLEAN,
        uuid_val UUID,
        bytes_val BINARY(16),
        local_date_val DATE,
        local_time_val TIME,
        local_datetime_val TIMESTAMP,
        offset_datetime_val TIMESTAMP WITH TIME ZONE,
        big_int_val DECIMAL(38, 0)
      )
    """)
    stmt.execute("DELETE FROM test_users")
    stmt.execute("DELETE FROM test_products")
    stmt.execute("DELETE FROM test_all_types")
    stmt.execute("INSERT INTO test_users (name, age, email) VALUES ('Alice', 25, 'alice@example.com')")
    stmt.execute("INSERT INTO test_users (name, age, email) VALUES ('Bob', 30, NULL)")
    stmt.execute("INSERT INTO test_products (name, price, created_at) VALUES ('Widget', 99.99, '2024-01-15 10:30:00')")
    // 插入扩展类型测试数据
    stmt.execute("""
      INSERT INTO test_all_types (
        short_val, byte_val, float_val, double_val, bool_val,
        uuid_val, bytes_val, local_date_val, local_time_val, local_datetime_val,
        offset_datetime_val, big_int_val
      ) VALUES (
        100, 50, 3.14, 2.718281828, true,
        '550e8400-e29b-41d4-a716-446655440000', X'0102030405060708090A0B0C0D0E0F10',
        '2024-06-15', '14:30:00', '2024-06-15 14:30:00',
        '2024-06-15 14:30:00+08:00', 12345678901234567890
      )
    """)
    stmt.close()
  }

  override def spec = suite("CodecSpec")(
    suite("Decoder - primitive types")(
      test("decode Int") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT age FROM test_users WHERE name = 'Alice'")
          rs.next()
          val dec = Decoder[Int]
          val result = dec.decode(rs, 0)
          assertTrue(result == 25)
        }
      },

      test("decode Long") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT id FROM test_users WHERE name = 'Alice'")
          rs.next()
          val dec = Decoder[Long]
          val result = dec.decode(rs, 0)
          assertTrue(result > 0L)
        }
      },

      test("decode String") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT name FROM test_users WHERE age = 25")
          rs.next()
          val dec = Decoder[String]
          val result = dec.decode(rs, 0)
          assertTrue(result == "Alice")
        }
      },

      test("decode BigDecimal") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT price FROM test_products")
          rs.next()
          val dec = Decoder[BigDecimal]
          val result = dec.decode(rs, 0)
          assertTrue(result == BigDecimal("99.99"))
        }
      },

      test("decode Instant") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT created_at FROM test_products")
          rs.next()
          val dec = Decoder[Instant]
          val result = dec.decode(rs, 0)
          // Instant 从 TIMESTAMP 读取，验证非空即可
          assertTrue(result != null)
        }
      },

      test("decode Short") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT short_val FROM test_all_types")
          rs.next()
          val dec = Decoder[Short]
          val result = dec.decode(rs, 0)
          assertTrue(result == 100.toShort)
        }
      },

      test("decode Byte") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT byte_val FROM test_all_types")
          rs.next()
          val dec = Decoder[Byte]
          val result = dec.decode(rs, 0)
          assertTrue(result == 50.toByte)
        }
      },

      test("decode Float") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT float_val FROM test_all_types")
          rs.next()
          val dec = Decoder[Float]
          val result = dec.decode(rs, 0)
          assertTrue(math.abs(result - 3.14f) < 0.01f)
        }
      },

      test("decode Double") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT double_val FROM test_all_types")
          rs.next()
          val dec = Decoder[Double]
          val result = dec.decode(rs, 0)
          assertTrue(math.abs(result - 2.718281828) < 0.0001)
        }
      },

      test("decode Boolean") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT bool_val FROM test_all_types")
          rs.next()
          val dec = Decoder[Boolean]
          val result = dec.decode(rs, 0)
          assertTrue(result == true)
        }
      },

      test("decode UUID") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT uuid_val FROM test_all_types")
          rs.next()
          val dec = Decoder[UUID]
          val result = dec.decode(rs, 0)
          assertTrue(result == UUID.fromString("550e8400-e29b-41d4-a716-446655440000"))
        }
      },

      test("decode Array[Byte]") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT bytes_val FROM test_all_types")
          rs.next()
          val dec = Decoder[Array[Byte]]
          val result = dec.decode(rs, 0)
          assertTrue(result.length == 16, result(0) == 1.toByte)
        }
      },

      test("decode BigInt") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT big_int_val FROM test_all_types")
          rs.next()
          val dec = Decoder[BigInt]
          val result = dec.decode(rs, 0)
          assertTrue(result == BigInt("12345678901234567890"))
        }
      },

      test("decode LocalDate") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT local_date_val FROM test_all_types")
          rs.next()
          val dec = Decoder[LocalDate]
          val result = dec.decode(rs, 0)
          assertTrue(result == LocalDate.of(2024, 6, 15))
        }
      },

      test("decode LocalTime") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT local_time_val FROM test_all_types")
          rs.next()
          val dec = Decoder[LocalTime]
          val result = dec.decode(rs, 0)
          assertTrue(result == LocalTime.of(14, 30, 0))
        }
      },

      test("decode LocalDateTime") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT local_datetime_val FROM test_all_types")
          rs.next()
          val dec = Decoder[LocalDateTime]
          val result = dec.decode(rs, 0)
          assertTrue(result == LocalDateTime.of(2024, 6, 15, 14, 30, 0))
        }
      }
    ),

    suite("Decoder - Option")(
      test("decode Option[String] with value") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT email FROM test_users WHERE name = 'Alice'")
          rs.next()
          val dec = Decoder[Option[String]]
          val result = dec.decode(rs, 0)
          assertTrue(result == Some("alice@example.com"))
        }
      },

      test("decode Option[String] with null") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT email FROM test_users WHERE name = 'Bob'")
          rs.next()
          val dec = Decoder[Option[String]]
          val result = dec.decode(rs, 0)
          assertTrue(result.isEmpty)
        }
      }
    ),

    suite("Decoder - Tuple")(
      test("decode tuple2") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT name, age FROM test_users WHERE name = 'Alice'")
          rs.next()
          val dec = Decoder[(String, Int)]
          val result = dec.decode(rs, 0)
          assertTrue(result == ("Alice", 25))
        }
      },

      test("decode tuple3") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT name, age, email FROM test_users WHERE name = 'Alice'")
          rs.next()
          val dec = Decoder[(String, Int, Option[String])]
          val result = dec.decode(rs, 0)
          assertTrue(result == ("Alice", 25, Some("alice@example.com")))
        }
      }
    ),

    suite("Decoder - case class")(
      test("decode TestUser") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT id, name, age, email FROM test_users WHERE name = 'Alice'")
          rs.next()
          val dec = Decoder[TestUser]
          val result = dec.decode(rs, 0)
          assertTrue(
            result.name == "Alice",
            result.age == 25,
            result.email == Some("alice@example.com")
          )
        }
      },

      test("decode TestUser with null email") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT id, name, age, email FROM test_users WHERE name = 'Bob'")
          rs.next()
          val dec = Decoder[TestUser]
          val result = dec.decode(rs, 0)
          assertTrue(
            result.name == "Bob",
            result.age == 30,
            result.email.isEmpty
          )
        }
      },

      test("decode TestProduct") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT id, name, price, created_at FROM test_products")
          rs.next()
          val dec = Decoder[TestProduct]
          val result = dec.decode(rs, 0)
          assertTrue(
            result.name == "Widget",
            result.price == BigDecimal("99.99")
          )
        }
      },

      test("decoder arity for case class") {
        val dec = Decoder[TestUser]
        assertTrue(dec.arity == 4)
      }
    ),

    suite("Encoder - PreparedStatement")(
      test("encode and insert values") {
        withConnection { conn =>
          initDb(conn)
          val ps = conn.prepareStatement("INSERT INTO test_users (name, age, email) VALUES (?, ?, ?)")
          Encoder[String].encode(ps, 1, "Charlie")
          Encoder[Int].encode(ps, 2, 35)
          Encoder[Option[String]].encode(ps, 3, Some("charlie@example.com"))
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT name, age, email FROM test_users WHERE name = 'Charlie'")
          rs.next()
          assertTrue(
            rs.getString(1) == "Charlie",
            rs.getInt(2) == 35,
            rs.getString(3) == "charlie@example.com"
          )
        }
      },

      test("encode Option None as null") {
        withConnection { conn =>
          initDb(conn)
          val ps = conn.prepareStatement("INSERT INTO test_users (name, age, email) VALUES (?, ?, ?)")
          Encoder[String].encode(ps, 1, "David")
          Encoder[Int].encode(ps, 2, 40)
          Encoder[Option[String]].encode(ps, 3, None)
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT email FROM test_users WHERE name = 'David'")
          rs.next()
          assertTrue(rs.getString(1) == null)
        }
      },

      test("encode BigDecimal") {
        withConnection { conn =>
          initDb(conn)
          val ps = conn.prepareStatement("INSERT INTO test_products (name, price, created_at) VALUES (?, ?, ?)")
          Encoder[String].encode(ps, 1, "Gadget")
          Encoder[BigDecimal].encode(ps, 2, BigDecimal("199.50"))
          Encoder[Instant].encode(ps, 3, Instant.now())
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT price FROM test_products WHERE name = 'Gadget'")
          rs.next()
          assertTrue(rs.getBigDecimal(1).compareTo(new java.math.BigDecimal("199.50")) == 0)
        }
      },

      test("encode Long") {
        withConnection { conn =>
          initDb(conn)
          val ps = conn.prepareStatement("INSERT INTO test_all_types (big_int_val) VALUES (?)")
          Encoder[Long].encode(ps, 1, 9876543210L)
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT big_int_val FROM test_all_types ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(rs.getLong(1) == 9876543210L)
        }
      },

      test("encode Short") {
        withConnection { conn =>
          initDb(conn)
          val ps = conn.prepareStatement("INSERT INTO test_all_types (short_val) VALUES (?)")
          Encoder[Short].encode(ps, 1, 200.toShort)
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT short_val FROM test_all_types ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(rs.getShort(1) == 200.toShort)
        }
      },

      test("encode Byte") {
        withConnection { conn =>
          initDb(conn)
          val ps = conn.prepareStatement("INSERT INTO test_all_types (byte_val) VALUES (?)")
          Encoder[Byte].encode(ps, 1, 100.toByte)
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT byte_val FROM test_all_types ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(rs.getByte(1) == 100.toByte)
        }
      },

      test("encode Float") {
        withConnection { conn =>
          initDb(conn)
          val ps = conn.prepareStatement("INSERT INTO test_all_types (float_val) VALUES (?)")
          Encoder[Float].encode(ps, 1, 1.5f)
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT float_val FROM test_all_types ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(math.abs(rs.getFloat(1) - 1.5f) < 0.01f)
        }
      },

      test("encode Double") {
        withConnection { conn =>
          initDb(conn)
          val ps = conn.prepareStatement("INSERT INTO test_all_types (double_val) VALUES (?)")
          Encoder[Double].encode(ps, 1, 3.14159)
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT double_val FROM test_all_types ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(math.abs(rs.getDouble(1) - 3.14159) < 0.0001)
        }
      },

      test("encode Boolean") {
        withConnection { conn =>
          initDb(conn)
          val ps = conn.prepareStatement("INSERT INTO test_all_types (bool_val) VALUES (?)")
          Encoder[Boolean].encode(ps, 1, false)
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT bool_val FROM test_all_types ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(rs.getBoolean(1) == false)
        }
      },

      test("encode UUID") {
        withConnection { conn =>
          initDb(conn)
          val uuid = UUID.fromString("12345678-1234-1234-1234-123456789abc")
          val ps = conn.prepareStatement("INSERT INTO test_all_types (uuid_val) VALUES (?)")
          Encoder[UUID].encode(ps, 1, uuid)
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT uuid_val FROM test_all_types ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(rs.getString(1) == "12345678-1234-1234-1234-123456789abc")
        }
      },

      test("encode Array[Byte]") {
        withConnection { conn =>
          initDb(conn)
          val bytes = Array[Byte](1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)
          val ps = conn.prepareStatement("INSERT INTO test_all_types (bytes_val) VALUES (?)")
          Encoder[Array[Byte]].encode(ps, 1, bytes)
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT bytes_val FROM test_all_types ORDER BY id DESC LIMIT 1")
          rs.next()
          val result = rs.getBytes(1)
          assertTrue(result.length == 16, result(0) == 1.toByte)
        }
      },

      test("encode BigInt") {
        withConnection { conn =>
          initDb(conn)
          val ps = conn.prepareStatement("INSERT INTO test_all_types (big_int_val) VALUES (?)")
          Encoder[BigInt].encode(ps, 1, BigInt("98765432109876543210"))
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT big_int_val FROM test_all_types ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(rs.getBigDecimal(1).toBigInteger == BigInt("98765432109876543210").bigInteger)
        }
      },

      test("encode LocalDate") {
        withConnection { conn =>
          initDb(conn)
          val date = LocalDate.of(2025, 1, 15)
          val ps = conn.prepareStatement("INSERT INTO test_all_types (local_date_val) VALUES (?)")
          Encoder[LocalDate].encode(ps, 1, date)
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT local_date_val FROM test_all_types ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(rs.getObject(1, classOf[LocalDate]) == date)
        }
      },

      test("encode LocalTime") {
        withConnection { conn =>
          initDb(conn)
          val time = LocalTime.of(10, 30, 45)
          val ps = conn.prepareStatement("INSERT INTO test_all_types (local_time_val) VALUES (?)")
          Encoder[LocalTime].encode(ps, 1, time)
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT local_time_val FROM test_all_types ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(rs.getObject(1, classOf[LocalTime]) == time)
        }
      },

      test("encode LocalDateTime") {
        withConnection { conn =>
          initDb(conn)
          val datetime = LocalDateTime.of(2025, 1, 15, 10, 30, 45)
          val ps = conn.prepareStatement("INSERT INTO test_all_types (local_datetime_val) VALUES (?)")
          Encoder[LocalDateTime].encode(ps, 1, datetime)
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT local_datetime_val FROM test_all_types ORDER BY id DESC LIMIT 1")
          rs.next()
          assertTrue(rs.getObject(1, classOf[LocalDateTime]) == datetime)
        }
      },

      test("encode Instant") {
        withConnection { conn =>
          initDb(conn)
          val instant = Instant.parse("2025-01-15T10:30:45Z")
          val ps = conn.prepareStatement("INSERT INTO test_all_types (local_datetime_val) VALUES (?)")
          Encoder[Instant].encode(ps, 1, instant)
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT local_datetime_val FROM test_all_types ORDER BY id DESC LIMIT 1")
          rs.next()
          val result = rs.getTimestamp(1).toInstant
          assertTrue(result == instant)
        }
      }
    ),

    suite("Encoder - toParam")(
      test("Int toParam returns IntP") {
        import sorm.ast.SqlParam.*
        val result = Encoder[Int].toParam(42)
        assertTrue(result == IntP(42))
      },

      test("Long toParam returns LongP") {
        import sorm.ast.SqlParam.*
        val result = Encoder[Long].toParam(123456789L)
        assertTrue(result == LongP(123456789L))
      },

      test("String toParam returns StringP") {
        import sorm.ast.SqlParam.*
        val result = Encoder[String].toParam("hello")
        assertTrue(result == StringP("hello"))
      },

      test("null String toParam returns NullP") {
        import sorm.ast.SqlParam.*
        val result = Encoder[String].toParam(null)
        assertTrue(result == NullP)
      },

      test("Option Some toParam returns inner param") {
        import sorm.ast.SqlParam.*
        val result = Encoder[Option[Int]].toParam(Some(42))
        assertTrue(result == IntP(42))
      },

      test("Option None toParam returns NullP") {
        import sorm.ast.SqlParam.*
        val result = Encoder[Option[Int]].toParam(None)
        assertTrue(result == NullP)
      },

      test("Boolean true toParam returns BooleanP(true)") {
        import sorm.ast.SqlParam.*
        val result = Encoder[Boolean].toParam(true)
        assertTrue(result == BooleanP(true))
      },

      test("Boolean false toParam returns BooleanP(false)") {
        import sorm.ast.SqlParam.*
        val result = Encoder[Boolean].toParam(false)
        assertTrue(result == BooleanP(false))
      }
    ),

    suite("FieldEncoder")(
      test("extract fields from TestUser") {
        import sorm.ast.SqlParam.*
        val user = TestUser(1L, "Eve", 28, Some("eve@example.com"))
        val enc = FieldEncoder[TestUser]
        val fields = enc.fields(user)
        assertTrue(
          fields.length == 4,
          fields.contains(("id", LongP(1L))),
          fields.contains(("name", StringP("Eve"))),
          fields.contains(("age", IntP(28))),
          fields.contains(("email", StringP("eve@example.com")))
        )
      },

      test("extract fields with None") {
        import sorm.ast.SqlParam.*
        val user = TestUser(2L, "Frank", 33, None)
        val enc = FieldEncoder[TestUser]
        val fields = enc.fields(user)
        assertTrue(
          fields.exists { case ("email", v) => v == NullP; case _ => false }
        )
      }
    )
  ) @@ TestAspect.sequential
}
