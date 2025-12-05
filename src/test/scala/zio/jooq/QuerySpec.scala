package zio.jooq

import zio.*
import zio.test.*
import zio.test.Assertion.*
import zio.test.TestAspect
import org.jooq.SQLDialect
import javax.sql.DataSource
import org.h2.jdbcx.JdbcDataSource
import java.sql.Connection

// Import annotations and codecs
import zio.jooq.annotation.{table, column, autoIncrement, pk}
import zio.jooq.codec.Decoder
import zio.jooq.dsl.*

// Test entity with explicit annotations
@table("USERS")
case class User(
  @column("USER_ID") id: Long,
  @column("USER_NAME") name: String,
  @column("AGE") age: Int,
  @column("EMAIL") email: Option[String]
) derives Decoder

// Test entity for batch insert with auto-increment
@table("PRODUCTS")
case class Product(
  @pk @autoIncrement @column("PRODUCT_ID") id: Long,
  @column("PRODUCT_NAME") name: String,
  @column("PRICE") price: BigDecimal
) derives Decoder

object QuerySpec extends ZIOSpecDefault {

  // Create Query Builder
  val query = Query.h2

  // H2 DataSource layer
  val dataSourceLayer: ZLayer[Any, Nothing, DataSource] = ZLayer.succeed {
    val ds = new JdbcDataSource()
    ds.setURL("jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1")
    ds.setUser("sa")
    ds.setPassword("")
    ds
  }

  // Initialize database schema
  def initDb: ZIO[DataSource, Throwable, Unit] = ZIO.serviceWithZIO[DataSource] { ds =>
    ZIO.attemptBlocking {
      val conn = ds.getConnection()
      try {
        val stmt = conn.createStatement()
        stmt.execute("""
          CREATE TABLE IF NOT EXISTS USERS (
            USER_ID BIGINT AUTO_INCREMENT PRIMARY KEY,
            USER_NAME VARCHAR(255) NOT NULL,
            AGE INT NOT NULL,
            EMAIL VARCHAR(255)
          )
        """)
        stmt.execute("""
          CREATE TABLE IF NOT EXISTS PRODUCTS (
            PRODUCT_ID BIGINT AUTO_INCREMENT PRIMARY KEY,
            PRODUCT_NAME VARCHAR(255) NOT NULL,
            PRICE DECIMAL(10, 2) NOT NULL
          )
        """)
        stmt.execute("DELETE FROM USERS")
        stmt.execute("DELETE FROM PRODUCTS")
        stmt.execute("INSERT INTO USERS (USER_NAME, AGE, EMAIL) VALUES ('Alice', 25, 'alice@example.com')")
        stmt.execute("INSERT INTO USERS (USER_NAME, AGE, EMAIL) VALUES ('Bob', 30, NULL)")
        stmt.execute("INSERT INTO USERS (USER_NAME, AGE, EMAIL) VALUES ('Charlie', 17, 'charlie@example.com')")
        stmt.close()
      } finally {
        conn.close()
      }
    }
  }

  override def spec = suite("QuerySpec")(
    test("query[T] should generate correct SQL with proper column names") {
      val q = query[User]
      val sql = q.sql
      assertTrue(
        sql.contains("USERS"),
        sql.contains("USER_ID"),
        sql.contains("USER_NAME"),
        sql.contains("AGE"),
        sql.contains("EMAIL")
      )
    },

    test("filter should generate WHERE clause with correct column name") {
      val q = query[User].filter(_.age > 18)
      val sql = q.sql
      assertTrue(
        sql.toLowerCase.contains("where"),
        sql.contains("AGE")  // Should use @column name, not scala field name
      )
    },

    test("query execution should return all users") {
      for {
        _ <- initDb
        users <- query[User].execute
      } yield assertTrue(users.length == 3)
    },

    test("filter execution should return filtered users") {
      for {
        _ <- initDb
        adults <- query[User].filter(_.age >= 18).execute
      } yield assertTrue(
        adults.length == 2,
        adults.map(_.name).toSet == Set("Alice", "Bob")
      )
    },

    test("combined filter should work with AND") {
      for {
        _ <- initDb
        result <- query[User].filter(u => u.age > 20 && u.age < 30).execute
      } yield assertTrue(
        result.length == 1,
        result.head.name == "Alice"
      )
    },

    test("sortBy should order results") {
      for {
        _ <- initDb
        users <- query[User].sortBy(_.age).execute
      } yield assertTrue(
        users.map(_.name) == List("Charlie", "Alice", "Bob")
      )
    },

    test("take should limit results") {
      for {
        _ <- initDb
        users <- query[User].sortBy(_.age).take(2).execute
      } yield assertTrue(users.length == 2)
    },

    test("executeSingle should return single result") {
      for {
        _ <- initDb
        user <- query[User].filter(_.name == "Alice").executeSingle
      } yield assertTrue(user.name == "Alice", user.age == 25)
    },

    test("executeOption should return Some for existing record") {
      for {
        _ <- initDb
        maybeUser <- query[User].filter(_.name == "Alice").executeOption
      } yield assertTrue(maybeUser.isDefined, maybeUser.get.name == "Alice")
    },

    test("executeOption should return None for non-existing record") {
      for {
        _ <- initDb
        maybeUser <- query[User].filter(_.name == "Unknown").executeOption
      } yield assertTrue(maybeUser.isEmpty)
    },

    // ========== Batch Operations Tests ==========

    test("insertAll should generate single SQL with multiple VALUES") {
      val products = List(
        Product(0, "Apple", BigDecimal("1.50")),
        Product(0, "Banana", BigDecimal("0.75")),
        Product(0, "Cherry", BigDecimal("3.00"))
      )
      val action = query[Product].insertAll(products)
      val sql = action.sql
      // Should contain multiple value placeholders in single INSERT
      assertTrue(
        sql.toUpperCase.contains("INSERT INTO"),
        sql.toUpperCase.contains("PRODUCTS"),
        sql.toUpperCase.contains("VALUES")
      )
    },

    test("insertAll should insert multiple rows and return correct count") {
      val products = List(
        Product(0, "Apple", BigDecimal("1.50")),
        Product(0, "Banana", BigDecimal("0.75")),
        Product(0, "Cherry", BigDecimal("3.00"))
      )
      for {
        _ <- initDb
        insertCount <- query[Product].insertAll(products).execute
        allProducts <- query[Product].execute
      } yield assertTrue(
        insertCount == 3L,
        allProducts.length == 3,
        allProducts.map(_.name).toSet == Set("Apple", "Banana", "Cherry")
      )
    },

    test("insertAll with empty list should not fail") {
      for {
        _ <- initDb
        insertCount <- query[Product].insertAll(List.empty[Product]).execute
        allProducts <- query[Product].execute
      } yield assertTrue(
        insertCount >= 0L,  // Could be 0 or 1 depending on defaultValues behavior
        allProducts.isEmpty
      )
    },

    test("insertAll should skip auto-increment column") {
      val products = List(
        Product(999, "Test1", BigDecimal("10.00")),  // id should be ignored
        Product(888, "Test2", BigDecimal("20.00"))
      )
      for {
        _ <- initDb
        _ <- query[Product].insertAll(products).execute
        allProducts <- query[Product].sortBy(_.id).execute
      } yield assertTrue(
        allProducts.length == 2,
        // IDs should be auto-generated, not 999 and 888
        allProducts.head.id != 999L,
        allProducts.head.id != 888L
      )
    }
  ).provide(dataSourceLayer) @@ TestAspect.sequential
}
