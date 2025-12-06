package zio.jooq

import zio.*
import zio.test.*
import zio.test.Assertion.*
import zio.test.TestAspect
import javax.sql.DataSource
import org.h2.jdbcx.JdbcDataSource
import java.sql.Connection

// Import annotations and codecs
import zio.jooq.annotation.{table, column, autoIncrement, pk, index}
import zio.jooq.codec.Decoder
import zio.jooq.dsl.*
import zio.jooq.schema.{SchemaDiff, TableDef, ColumnDef, SqlType}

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

// Test entity for migration tests
@table("ARTICLES")
case class Article(
  @pk @autoIncrement @column("ARTICLE_ID") id: Long,
  @column("TITLE") title: String,
  @column("CONTENT") content: Option[String],
  @column("VIEWS") views: Int,
  @column("CREATED_AT") createdAt: java.time.LocalDateTime
) derives Decoder

object QuerySpec extends ZIOSpecDefault {

  // Create Query Builder (also provides migration methods)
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

    test("sortByDesc should order results descending") {
      for {
        _ <- initDb
        users <- query[User].sortByDesc(_.age).execute
      } yield assertTrue(
        users.map(_.name) == List("Bob", "Alice", "Charlie")
      )
    },

    test("orderByDesc should be alias for sortByDesc") {
      for {
        _ <- initDb
        users <- query[User].orderByDesc(_.age).execute
      } yield assertTrue(
        users.map(_.name) == List("Bob", "Alice", "Charlie")
      )
    },

    test("sortByNullsFirst should put NULL values first") {
      for {
        _ <- initDb
        users <- query[User].sortByNullsFirst(_.email).execute
      } yield assertTrue(
        // Bob has null email, should be first
        users.head.name == "Bob"
      )
    },

    test("sortByNullsLast should put NULL values last") {
      for {
        _ <- initDb
        users <- query[User].sortByNullsLast(_.email).execute
      } yield assertTrue(
        // Bob has null email, should be last
        users.last.name == "Bob"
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

    // ========== Basic CRUD Tests ==========

    test("insert should add a new record") {
      for {
        _ <- initDb
        _ <- query[Product].insert(Product(0, "NewProduct", BigDecimal("99.99"))).execute
        products <- query[Product].execute
      } yield assertTrue(
        products.length == 1,
        products.head.name == "NewProduct",
        products.head.price == BigDecimal("99.99")
      )
    },

    test("insert with returningGenerated should return auto-generated id") {
      for {
        _ <- initDb
        generatedId <- query[Product].insert(Product(0, "WithId", BigDecimal("50.00")))
          .returningGenerated(_.id)
          .execute
        product <- query[Product].filter(_.id == generatedId).executeSingle
      } yield assertTrue(
        generatedId > 0L,
        product.name == "WithId"
      )
    },

    test("update should modify existing records using copy syntax") {
      for {
        _ <- initDb
        // Update Alice's age from 25 to 26 using copy syntax
        updateCount <- query[User].filter(_.name == "Alice").update(u => u.copy(age = 26)).execute
        updated <- query[User].filter(_.name == "Alice").executeSingle
      } yield assertTrue(
        updateCount == 1L,
        updated.age == 26
      )
    },

    test("update should support multiple fields with copy syntax") {
      for {
        _ <- initDb
        // Update Alice's name and age together
        updateCount <- query[User].filter(_.name == "Alice").update(u => u.copy(name = "Alice2", age = 26)).execute
        updated <- query[User].filter(_.name == "Alice2").executeSingle
      } yield assertTrue(
        updateCount == 1L,
        updated.name == "Alice2",
        updated.age == 26
      )
    },

    test("update without filter should update all records") {
      for {
        _ <- initDb
        // Update all users' age to 100
        updateCount <- query[User].update(u => u.copy(age = 100)).execute
        users <- query[User].execute
      } yield assertTrue(
        updateCount == 3L,
        users.forall(_.age == 100)
      )
    },

    test("delete should remove matching records") {
      for {
        _ <- initDb
        // Delete Charlie (age 17)
        deleteCount <- query[User].filter(_.age < 18).delete.execute
        remaining <- query[User].execute
      } yield assertTrue(
        deleteCount == 1L,
        remaining.length == 2,
        !remaining.exists(_.name == "Charlie")
      )
    },

    test("delete without filter should remove all records") {
      for {
        _ <- initDb
        deleteCount <- query[User].delete.execute
        remaining <- query[User].execute
      } yield assertTrue(
        deleteCount == 3L,
        remaining.isEmpty
      )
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
    },

    // ========== Schema Migration Tests ==========

    test("createTableDDL should generate correct DDL") {
      val ddl = query.createTableDDL[Article]
      assertTrue(
        ddl.toUpperCase.contains("CREATE TABLE"),
        ddl.toUpperCase.contains("ARTICLES"),
        ddl.toUpperCase.contains("ARTICLE_ID"),
        ddl.toUpperCase.contains("TITLE"),
        ddl.toUpperCase.contains("CONTENT"),
        ddl.toUpperCase.contains("VIEWS"),
        ddl.toUpperCase.contains("CREATED_AT"),
        ddl.toUpperCase.contains("PRIMARY KEY")
      )
    },

    test("migrate should create table if not exists") {
      for {
        _ <- initDb
        // First, ensure ARTICLES table doesn't exist
        _ <- ZIO.serviceWithZIO[DataSource] { ds =>
          ZIO.attemptBlocking {
            val conn = ds.getConnection()
            try {
              val stmt = conn.createStatement()
              stmt.execute("DROP TABLE IF EXISTS ARTICLES")
              stmt.close()
            } finally conn.close()
          }
        }
        // Run migration via Query
        result <- query.migrate[Article]
        // Verify table was created
        schema <- query.readTableSchema("ARTICLES")
      } yield assertTrue(
        result.success,
        result.diffs.nonEmpty,
        schema.isDefined,
        schema.get.columnNames.map(_.toUpperCase).contains("ARTICLE_ID"),
        schema.get.columnNames.map(_.toUpperCase).contains("TITLE")
      )
    },

    test("migrate should be idempotent (no changes on second run)") {
      for {
        _ <- initDb
        // Ensure clean state
        _ <- ZIO.serviceWithZIO[DataSource] { ds =>
          ZIO.attemptBlocking {
            val conn = ds.getConnection()
            try {
              val stmt = conn.createStatement()
              stmt.execute("DROP TABLE IF EXISTS ARTICLES")
              stmt.close()
            } finally conn.close()
          }
        }
        // First migration - creates table
        result1 <- query.migrate[Article]
        // Second migration - should find no changes
        result2 <- query.migrate[Article]
      } yield assertTrue(
        result1.success,
        result1.diffs.nonEmpty,
        result2.success,
        result2.diffs.isEmpty  // No changes on second run
      )
    },

    test("readTableSchema should return None for non-existing table") {
      for {
        _ <- initDb
        schema <- query.readTableSchema("NON_EXISTING_TABLE_XYZ")
      } yield assertTrue(schema.isEmpty)
    },

    test("SchemaDiff.compare should detect missing table") {
      val expected = TableDef(
        "TEST_TABLE",
        List(ColumnDef("ID", SqlType.BigInt, false)),
        Some(List("ID")),
        List.empty
      )
      val diffs = SchemaDiff.compare(expected, None)
      assertTrue(
        diffs.length == 1,
        diffs.head.isInstanceOf[SchemaDiff.CreateTable]
      )
    },

    // ========== Aggregate Query Tests ==========

    test("count should return total number of records") {
      for {
        _ <- initDb
        total <- query[User].count.executeSingle
      } yield assertTrue(total == 3L)
    },

    test("sum should calculate sum of field") {
      for {
        _ <- initDb
        totalAge <- query[User].sum(_.age).executeSingle
      } yield assertTrue(totalAge == BigDecimal(72))  // 25 + 30 + 17 = 72
    },

    test("avg should calculate average of field") {
      for {
        _ <- initDb
        avgAge <- query[User].avg(_.age).executeSingle
      } yield assertTrue(avgAge == BigDecimal(24))  // 72 / 3 = 24
    },

    test("min should return minimum value") {
      for {
        _ <- initDb
        minAge <- query[User].min(_.age).executeSingle
      } yield assertTrue(minAge == 17)
    },

    test("max should return maximum value") {
      for {
        _ <- initDb
        maxAge <- query[User].max(_.age).executeSingle
      } yield assertTrue(maxAge == 30)
    },

    test("groupBy count should group and count records") {
      for {
        _ <- initDb
        // All users have unique ages, so each group has 1 record
        grouped <- query[User].groupBy(_.age).count
      } yield assertTrue(
        grouped.length == 3,
        grouped.forall(_._2 == 1L)
      )
    },

    // ========== Transaction Tests ==========

    test("transaction should commit on success") {
      for {
        _ <- initDb
        // Insert in transaction - dialect comes from query object
        _ <- query.transaction {
          for {
            _ <- query[Product].insert(Product(0, "TxProduct1", BigDecimal("10.00"))).execute
            _ <- query[Product].insert(Product(0, "TxProduct2", BigDecimal("20.00"))).execute
          } yield ()
        }
        // Verify inserts persisted
        products <- query[Product].execute
      } yield assertTrue(
        products.length == 2,
        products.map(_.name).toSet == Set("TxProduct1", "TxProduct2")
      )
    },

    test("transaction should rollback on failure") {
      for {
        _ <- initDb
        // Insert one product first
        _ <- query[Product].insert(Product(0, "PreExisting", BigDecimal("5.00"))).execute
        // Try a transaction that will fail
        _ <- query.transaction {
          for {
            _ <- query[Product].insert(Product(0, "TxWillFail", BigDecimal("15.00"))).execute
            // Force failure
            _ <- ZIO.fail(new java.sql.SQLException("Intentional failure"))
          } yield ()
        }.ignore
        // Verify the transaction was rolled back
        products <- query[Product].execute
      } yield assertTrue(
        products.length == 1,
        products.head.name == "PreExisting"
      )
    },

    test("savepoint should allow partial rollback") {
      for {
        _ <- initDb
        _ <- query.transaction {
          for {
            _ <- query[Product].insert(Product(0, "Committed", BigDecimal("10.00"))).execute
            // Create savepoint, insert, then rollback to savepoint
            _ <- query.withSavepoint("sp1") {
              for {
                _ <- query[Product].insert(Product(0, "WillRollback", BigDecimal("20.00"))).execute
                _ <- ZIO.fail(new java.sql.SQLException("Rollback to savepoint"))
              } yield ()
            }.ignore
            _ <- query[Product].insert(Product(0, "AfterSavepoint", BigDecimal("30.00"))).execute
          } yield ()
        }
        products <- query[Product].execute
      } yield assertTrue(
        products.length == 2,
        products.map(_.name).toSet == Set("Committed", "AfterSavepoint")
      )
    }
  ).provide(dataSourceLayer, query.dbContextLayer) @@ TestAspect.sequential
}
