package sorm

import zio.*
import zio.test.*
import zio.test.Assertion.*
import zio.test.TestAspect
import sorm.codec.{Decoder, Encoder, FieldEncoder}
import java.sql.{Connection, DriverManager, ResultSet}
import java.time.{LocalDate, LocalDateTime}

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
  createdAt: LocalDateTime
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
    stmt.execute("DELETE FROM test_users")
    stmt.execute("DELETE FROM test_products")
    stmt.execute("INSERT INTO test_users (name, age, email) VALUES ('Alice', 25, 'alice@example.com')")
    stmt.execute("INSERT INTO test_users (name, age, email) VALUES ('Bob', 30, NULL)")
    stmt.execute("INSERT INTO test_products (name, price, created_at) VALUES ('Widget', 99.99, '2024-01-15 10:30:00')")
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

      test("decode LocalDateTime") {
        withConnection { conn =>
          initDb(conn)
          val rs = conn.createStatement().executeQuery("SELECT created_at FROM test_products")
          rs.next()
          val dec = Decoder[LocalDateTime]
          val result = dec.decode(rs, 0)
          assertTrue(
            result.getYear == 2024,
            result.getMonthValue == 1,
            result.getDayOfMonth == 15
          )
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
          Encoder[LocalDateTime].encode(ps, 3, LocalDateTime.of(2024, 6, 1, 12, 0))
          ps.executeUpdate()

          val rs = conn.createStatement().executeQuery("SELECT price FROM test_products WHERE name = 'Gadget'")
          rs.next()
          assertTrue(rs.getBigDecimal(1).compareTo(new java.math.BigDecimal("199.50")) == 0)
        }
      }
    ),

    suite("FieldEncoder")(
      test("extract fields from TestUser") {
        val user = TestUser(1L, "Eve", 28, Some("eve@example.com"))
        val enc = FieldEncoder[TestUser]
        val fields = enc.fields(user)
        assertTrue(
          fields.length == 4,
          fields.contains(("id", 1L)),
          fields.contains(("name", "Eve")),
          fields.contains(("age", 28)),
          fields.contains(("email", "eve@example.com"))
        )
      },

      test("extract fields with None") {
        val user = TestUser(2L, "Frank", 33, None)
        val enc = FieldEncoder[TestUser]
        val fields = enc.fields(user)
        assertTrue(
          fields.exists { case ("email", v) => v == null; case _ => false }
        )
      }
    )
  ) @@ TestAspect.sequential
}
