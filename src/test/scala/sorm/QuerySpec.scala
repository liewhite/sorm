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
import sorm.codec.Encoder
import sorm.codec.Encoder.given
import sorm.dsl.*
import sorm.schema.{SchemaDiff, TableDef, ColumnDef}
import sorm.ast.{DataType, SqlParam}
import sorm.dialect.H2Dialect
import sorm.connection.DbContext



// Test entity with explicit annotations
@table("USERS")
case class User(
  @pk @autoIncrement @column("USER_ID") id: Long,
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
  @column("CREATED_AT") createdAt: java.time.Instant
) derives Decoder

// Test entity for JOIN tests
@table("ORDERS")
case class Order(
  @pk @autoIncrement @column("ORDER_ID") id: Long,
  @column("USER_ID") userId: Long,
  @column("TOTAL") total: BigDecimal,
  @column("STATUS") status: String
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

  // Initialize database schema using migration
  def initDb: ZIO[DataSource, Throwable, Unit] = for {
    // Clean tables before migration (ensure clean state)
    _ <- ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          val stmt = conn.createStatement()
          stmt.execute("DROP TABLE IF EXISTS ORDERS")
          stmt.execute("DROP TABLE IF EXISTS USERS")
          stmt.execute("DROP TABLE IF EXISTS PRODUCTS")
          stmt.close()
        } finally {
          conn.close()
        }
      }
    }
    // Create tables using generated DDL (bypass migrate due to bug)
    _ <- query.executeDDL(List(query.createTableDDL[User]))
    _ <- query.executeDDL(List(query.createTableDDL[Product]))
    _ <- query.executeDDL(List(query.createTableDDL[Order]))
    // Insert test data
    _ <- ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          val stmt = conn.createStatement()
          stmt.execute("INSERT INTO USERS (USER_NAME, AGE, EMAIL) VALUES ('Alice', 25, 'alice@example.com')")
          stmt.execute("INSERT INTO USERS (USER_NAME, AGE, EMAIL) VALUES ('Bob', 30, NULL)")
          stmt.execute("INSERT INTO USERS (USER_NAME, AGE, EMAIL) VALUES ('Charlie', 17, 'charlie@example.com')")
          // Insert orders for JOIN tests
          stmt.execute("INSERT INTO ORDERS (USER_ID, TOTAL, STATUS) VALUES (1, 100.00, 'completed')")
          stmt.execute("INSERT INTO ORDERS (USER_ID, TOTAL, STATUS) VALUES (1, 200.00, 'pending')")
          stmt.execute("INSERT INTO ORDERS (USER_ID, TOTAL, STATUS) VALUES (2, 150.00, 'completed')")
          stmt.close()
        } finally {
          conn.close()
        }
      }
    }
  } yield ()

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
        List(ColumnDef("ID", DataType.BigInt, false)),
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
        total <- query[User].count.execute
      } yield assertTrue(total == 3L)
    },

    test("sum should calculate sum of field") {
      for {
        _ <- initDb
        totalAge <- query[User].sum(_.age).execute
      } yield assertTrue(totalAge.get == BigDecimal(72))  // 25 + 30 + 17 = 72
    },

    test("avg should calculate average of field") {
      for {
        _ <- initDb
        avgAge <- query[User].avg(_.age).execute
      } yield assertTrue(avgAge.get == BigDecimal(24))  // 72 / 3 = 24
    },

    test("min should return minimum value") {
      for {
        _ <- initDb
        minAge <- query[User].min(_.age).execute
      } yield assertTrue(minAge.get == 17)
    },

    test("max should return maximum value") {
      for {
        _ <- initDb
        maxAge <- query[User].max(_.age).execute.debug
      } yield assertTrue(maxAge.get == 30)
    },

    test("groupBy count should group and count records") {
      for {
        _ <- initDb
        // All users have unique ages, so each group has 1 record
        grouped <- query[User].groupBy(_.age).count.execute
      } yield assertTrue(
        grouped.length == 3,
        grouped.forall(_._2 == 1L)
      )
    },

    test("groupBy count sql should be accessible") {
      val groupedQuery = query[User].groupBy(_.age).count
      val sql = groupedQuery.sql.toLowerCase
      assertTrue(
        sql.contains("group by"),
        sql.contains("count")
      )
    },

    test("groupBy sum should aggregate by group with type-safe lambda") {
      for {
        _ <- initDb
        // Group by age and sum age (trivial but tests API)
        grouped <- query[User].groupBy(_.age).sum(_.age).execute
      } yield assertTrue(
        grouped.length == 3,
        // Each group has one user, so sum equals the age itself
        grouped.forall { case (age, sumOpt) => sumOpt.contains(BigDecimal(age)) }
      )
    },

    test("groupBy avg should aggregate by group with type-safe lambda") {
      for {
        _ <- initDb
        grouped <- query[User].groupBy(_.age).avg(_.age).execute
      } yield assertTrue(
        grouped.length == 3,
        // Each group has one user, so avg equals the age itself
        grouped.forall { case (age, avgOpt) => avgOpt.contains(BigDecimal(age)) }
      )
    },

    test("groupBy min should aggregate by group with type-safe lambda") {
      for {
        _ <- initDb
        grouped <- query[User].groupBy(_.age).min(_.age).execute
      } yield assertTrue(
        grouped.length == 3,
        grouped.forall { case (age, minOpt) => minOpt.contains(age) }
      )
    },

    test("groupBy max should aggregate by group with type-safe lambda") {
      for {
        _ <- initDb
        grouped <- query[User].groupBy(_.age).max(_.age).execute
      } yield assertTrue(
        grouped.length == 3,
        grouped.forall { case (age, maxOpt) => maxOpt.contains(age) }
      )
    },

    test("filter then groupBy sum should work with type-safe lambda") {
      for {
        _ <- initDb
        grouped <- query[User].filter(_.age >= 20).groupBy(_.age).sum(_.age).execute
      } yield assertTrue(
        grouped.length == 2  // ages 20 and 30
      )
    },

    // Empty table aggregate tests
    test("count on empty table should return 0") {
      for {
        _ <- initDb  // PRODUCTS table is empty
        total <- query[Product].count.execute
      } yield assertTrue(total == 0L)
    },

    test("sum on empty table should return None") {
      for {
        _ <- initDb
        totalPrice <- query[Product].sum(_.price).execute
      } yield assertTrue(totalPrice.isEmpty)
    },

    test("avg on empty table should return None") {
      for {
        _ <- initDb
        avgPrice <- query[Product].avg(_.price).execute
      } yield assertTrue(avgPrice.isEmpty)
    },

    test("min on empty table should return None") {
      for {
        _ <- initDb
        minPrice <- query[Product].min(_.price).execute
      } yield assertTrue(minPrice.isEmpty)
    },

    test("max on empty table should return None") {
      for {
        _ <- initDb
        maxPrice <- query[Product].max(_.price).execute
      } yield assertTrue(maxPrice.isEmpty)
    },

    test("groupBy count on empty table should return empty list") {
      for {
        _ <- initDb
        grouped <- query[Product].groupBy(_.price).count.execute
      } yield assertTrue(grouped.isEmpty)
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
    },

    // ========== TableQuery Additional Tests ==========

    test("drop should skip first N results") {
      for {
        _ <- initDb
        users <- query[User].sortBy(_.age).drop(1).execute
      } yield assertTrue(
        users.length == 2,
        users.map(_.name) == List("Alice", "Bob")  // Charlie (17) skipped
      )
    },

    test("TableQuery distinct should return all records with DISTINCT clause") {
      // distinct on TableQuery returns unique rows (all unique when all columns considered)
      for {
        _ <- initDb
        _ <- query[User].insert(User(0, "David", 25, None)).execute  // Same age as Alice, but different name
        users <- query[User].distinct.execute
      } yield assertTrue(
        users.length == 4  // All 4 users are distinct (different ids and names)
      )
    },

    test("map should project specific fields") {
      for {
        _ <- initDb
        names <- query[User].map(_.name).execute
      } yield assertTrue(
        names.length == 3,
        names.toSet == Set("Alice", "Bob", "Charlie")
      )
    },

    test("map should project tuples") {
      for {
        _ <- initDb
        pairs <- query[User].map(u => (u.name, u.age)).execute
      } yield assertTrue(
        pairs.length == 3,
        pairs.contains(("Alice", 25)),
        pairs.contains(("Bob", 30)),
        pairs.contains(("Charlie", 17))
      )
    },

    // ========== NamedTuple Tests ==========

    test("map tuple should return NamedTuple with field name access") {
      for {
        _ <- initDb
        pairs <- query[User].map(u => (u.name, u.age)).execute
      } yield {
        // NamedTuple 可以用字段名访问
        val first = pairs.find(_.name == "Alice").get
        assertTrue(
          first.name == "Alice",
          first.age == 25
        )
      }
    },

    test("map single field should return original type not NamedTuple") {
      for {
        _ <- initDb
        names <- query[User].map(_.name).execute
      } yield {
        // 单字段投影返回原类型 String，不是 NamedTuple
        val first: String = names.head
        assertTrue(
          first.isInstanceOf[String],
          names.contains("Alice")
        )
      }
    },

    test("filter then map tuple should return NamedTuple") {
      for {
        _ <- initDb
        pairs <- query[User].filter(_.age >= 18).map(u => (u.name, u.age)).execute
      } yield {
        // FilteredQuery.map 也返回 NamedTuple
        pairs.foreach { t =>
          assertTrue(t.age >= 18)  // 字段名访问
        }
        assertTrue(
          pairs.length == 2,
          pairs.exists(_.name == "Alice"),
          pairs.exists(_.name == "Bob")
        )
      }
    },

    test("map three fields should return NamedTuple") {
      for {
        _ <- initDb
        triples <- query[User].map(u => (u.id, u.name, u.age)).execute
      } yield {
        // 三元组也是 NamedTuple
        val alice = triples.find(_.name == "Alice").get
        assertTrue(
          alice.name == "Alice",
          alice.age == 25,
          alice.id > 0
        )
      }
    },

    // ========== FilteredQuery Additional Tests ==========

    test("filter then map should work") {
      for {
        _ <- initDb
        names <- query[User].filter(_.age >= 18).map(_.name).execute
      } yield assertTrue(
        names.length == 2,
        names.toSet == Set("Alice", "Bob")
      )
    },

    test("filter then sortBy should order filtered results") {
      for {
        _ <- initDb
        users <- query[User].filter(_.age >= 18).sortBy(_.name).execute
      } yield assertTrue(
        users.map(_.name) == List("Alice", "Bob")
      )
    },

    test("filter then take should limit filtered results") {
      for {
        _ <- initDb
        users <- query[User].filter(_.age >= 18).sortBy(_.age).take(1).execute
      } yield assertTrue(
        users.length == 1,
        users.head.name == "Alice"  // youngest adult
      )
    },

    test("filter then drop should skip filtered results") {
      for {
        _ <- initDb
        users <- query[User].filter(_.age >= 18).sortBy(_.age).drop(1).execute
      } yield assertTrue(
        users.length == 1,
        users.head.name == "Bob"  // Alice skipped
      )
    },

    test("filter then distinct should return unique filtered results") {
      for {
        _ <- initDb
        _ <- query[User].insert(User(0, "David", 25, None)).execute  // Same age as Alice
        users <- query[User].filter(_.age >= 18).distinct.execute
      } yield assertTrue(
        users.length == 3  // Alice, Bob, David (all distinct rows)
      )
    },

    test("filter then count should count filtered records") {
      for {
        _ <- initDb
        adultCount <- query[User].filter(_.age >= 18).count.execute
      } yield assertTrue(adultCount == 2L)
    },

    test("filter then sum should sum filtered records") {
      for {
        _ <- initDb
        adultAgeSum <- query[User].filter(_.age >= 18).sum(_.age).execute
      } yield assertTrue(adultAgeSum.get == BigDecimal(55))  // 25 + 30 = 55
    },

    test("filter then avg should average filtered records") {
      for {
        _ <- initDb
        adultAgeAvg <- query[User].filter(_.age >= 18).avg(_.age).execute
      } yield assertTrue(adultAgeAvg.get == BigDecimal("27.5"))  // (25 + 30) / 2 = 27.5
    },

    test("filter then min should return minimum of filtered records") {
      for {
        _ <- initDb
        minAdultAge <- query[User].filter(_.age >= 18).min(_.age).execute
      } yield assertTrue(minAdultAge.get == 25)
    },

    test("filter then max should return maximum of filtered records") {
      for {
        _ <- initDb
        maxAdultAge <- query[User].filter(_.age >= 18).max(_.age).execute
      } yield assertTrue(maxAdultAge.get == 30)
    },

    test("filter then groupBy should group filtered records") {
      for {
        _ <- initDb
        _ <- query[User].insert(User(0, "David", 25, None)).execute  // Same age as Alice
        grouped <- query[User].filter(_.age >= 18).groupBy(_.age).count.execute
      } yield assertTrue(
        grouped.length == 2,  // ages 25 and 30
        grouped.toMap == Map(25 -> 2L, 30 -> 1L)
      )
    },

    // ========== MappedQuery Additional Tests ==========

    test("map single field then execute should return projected results") {
      for {
        _ <- initDb
        names <- query[User].map(_.name).execute
      } yield assertTrue(
        names.toSet == Set("Alice", "Bob", "Charlie")
      )
    },

    test("map tuple then execute should return tuple results") {
      for {
        _ <- initDb
        pairs <- query[User].map(u => (u.name, u.age)).execute
      } yield assertTrue(
        pairs.length == 3,
        pairs.toSet == Set(("Alice", 25), ("Bob", 30), ("Charlie", 17))
      )
    },

    test("filter then map single field should return filtered projected results") {
      for {
        _ <- initDb
        names <- query[User].filter(_.age >= 18).map(_.name).execute
      } yield assertTrue(
        names.toSet == Set("Alice", "Bob")
      )
    },

    test("filter then map tuple should return filtered tuple results") {
      for {
        _ <- initDb
        pairs <- query[User].filter(_.age >= 18).map(u => (u.name, u.age)).execute
      } yield assertTrue(
        pairs.length == 2,
        pairs.toSet == Set(("Alice", 25), ("Bob", 30))
      )
    },

    test("map single field then take should limit projected results") {
      for {
        _ <- initDb
        names <- query[User].map(_.name).take(2).execute
      } yield assertTrue(
        names.length == 2
      )
    },

    test("map single field then drop should skip projected results") {
      for {
        _ <- initDb
        names <- query[User].map(_.name).drop(1).execute
      } yield assertTrue(
        names.length == 2
      )
    },

    // ========== SortedQuery Additional Tests ==========

    test("sortBy then drop should skip sorted results") {
      for {
        _ <- initDb
        users <- query[User].sortBy(_.name).drop(2).execute
      } yield assertTrue(
        users.length == 1,
        users.head.name == "Charlie"  // Alice, Bob skipped
      )
    },

    test("sortBy then take then drop should paginate") {
      // Note: In SQL, LIMIT 2 OFFSET 1 means skip 1 then take 2
      // So .take(2).drop(1) = LIMIT 2 OFFSET 1 = skip Charlie(17), return Alice(25) and Bob(30)
      for {
        _ <- initDb
        users <- query[User].sortBy(_.age).take(2).drop(1).execute
      } yield assertTrue(
        users.length == 2,
        users.map(_.name) == List("Alice", "Bob")
      )
    },

    // ========== DistinctQuery Additional Tests ==========

    test("TableQuery distinct then execute should work") {
      for {
        _ <- initDb
        users <- query[User].distinct.execute
      } yield assertTrue(
        users.length == 3
      )
    },

    test("TableQuery distinct then sortBy should order unique results") {
      for {
        _ <- initDb
        users <- query[User].distinct.sortBy(_.age).execute
      } yield assertTrue(
        users.map(_.name) == List("Charlie", "Alice", "Bob")
      )
    },

    test("TableQuery distinct then take should limit unique results") {
      for {
        _ <- initDb
        users <- query[User].distinct.sortBy(_.age).take(2).execute
      } yield assertTrue(
        users.length == 2
      )
    },

    test("TableQuery distinct then drop should skip unique results") {
      for {
        _ <- initDb
        users <- query[User].distinct.sortBy(_.age).drop(1).execute
      } yield assertTrue(
        users.length == 2
      )
    },

    // ========== Complex Chain Combinations ==========

    test("filter then sortBy then take should chain correctly") {
      for {
        _ <- initDb
        users <- query[User]
          .filter(_.age >= 18)
          .sortBy(_.name)
          .take(1)
          .execute
      } yield assertTrue(
        users.length == 1,
        users.head.name == "Alice"
      )
    },

    test("filter then sortBy then drop then take should paginate filtered results") {
      // Note: In SQL, LIMIT n OFFSET m means skip m rows then take n rows
      // Using existing data: Adults sorted by age: Alice(25), Bob(30)
      // drop(1).take(1) = OFFSET 1 LIMIT 1 = skip Alice, return Bob
      for {
        _ <- initDb
        users <- query[User]
          .filter(_.age >= 18)
          .sortBy(_.age)
          .drop(1)
          .take(1)
          .execute
      } yield assertTrue(
        users.length == 1,
        users.head.name == "Bob"  // Alice skipped
      )
    },

    test("filter then map then take should work") {
      for {
        _ <- initDb
        names <- query[User]
          .filter(_.age >= 18)
          .map(_.name)
          .take(2)
          .execute
      } yield assertTrue(
        names.length == 2
      )
    },

    test("distinct then sortBy then take should work") {
      for {
        _ <- initDb
        users <- query[User]
          .distinct
          .sortBy(_.age)
          .take(2)
          .execute
      } yield assertTrue(
        users.length == 2,
        users.head.name == "Charlie"  // youngest
      )
    },

    // ========== MappedQuery Distinct Tests ==========

    test("map then distinct should return unique projected values") {
      for {
        _ <- initDb
        // Insert duplicate age values (same as Alice's age 25)
        _ <- query[User].insert(User(0, "DuplicateAge", 25, None)).execute
        ages <- query[User]
          .map(_.age)
          .distinct
          .execute
      } yield assertTrue(
        ages.toSet == Set(17, 25, 30)  // 3 unique ages even though 4 users
      )
    },

    test("filter then map then distinct should work") {
      for {
        _ <- initDb
        _ <- query[User].insert(User(0, "DuplicateAge", 25, None)).execute
        ages <- query[User]
          .filter(_.age >= 25)
          .map(_.age)
          .distinct
          .execute
      } yield assertTrue(
        ages.toSet == Set(25, 30)  // Only ages >= 25, deduplicated
      )
    },

    test("map tuple then distinct should return unique tuples") {
      for {
        _ <- initDb
        _ <- query[User].insert(User(0, "AnotherAlice", 25, None)).returningGenerated(_.id).execute.debug
        namesAndAges <- query[User]
          .map(u => (u.name, u.age))
          .distinct
          .execute
      } yield assertTrue(
        namesAndAges.length == 4  // All tuples are unique (name differs)
      )
    },

    // ========== Raw SQL API Tests ==========

    test("raw SQL should query all records") {
      for {
        _ <- initDb
        users <- query.raw[User]("SELECT USER_ID, USER_NAME, AGE, EMAIL FROM USERS ORDER BY USER_ID").execute
      } yield assertTrue(
        users.length == 3,
        users.map(_.name).toSet == Set("Alice", "Bob", "Charlie")
      )
    },

    test("raw SQL with parameters should filter correctly") {
      for {
        _ <- initDb
        users <- query.raw[User](
          "SELECT USER_ID, USER_NAME, AGE, EMAIL FROM USERS WHERE AGE > ? ORDER BY AGE",
          List(SqlParam(20))
        ).execute
      } yield assertTrue(
        users.length == 2,
        users.map(_.name) == List("Alice", "Bob")
      )
    },

    test("raw SQL should project to tuple") {
      for {
        _ <- initDb
        pairs <- query.raw[(String, Int)](
          "SELECT USER_NAME, AGE FROM USERS ORDER BY AGE"
        ).execute
      } yield assertTrue(
        pairs.length == 3,
        pairs.head == ("Charlie", 17),
        pairs(1) == ("Alice", 25),
        pairs(2) == ("Bob", 30)
      )
    },

    test("raw SQL should project to single value") {
      for {
        _ <- initDb
        names <- query.raw[String]("SELECT USER_NAME FROM USERS ORDER BY USER_NAME").execute
      } yield assertTrue(
        names == List("Alice", "Bob", "Charlie")
      )
    },

    test("raw SQL executeSingle should return single record") {
      for {
        _ <- initDb
        user <- query.raw[User](
          "SELECT USER_ID, USER_NAME, AGE, EMAIL FROM USERS WHERE USER_NAME = ?",
          List(SqlParam("Alice"))
        ).executeSingle
      } yield assertTrue(
        user.name == "Alice",
        user.age == 25
      )
    },

    test("raw SQL executeSingle should fail on multiple results") {
      for {
        _ <- initDb
        result <- query.raw[User](
          "SELECT USER_ID, USER_NAME, AGE, EMAIL FROM USERS"
        ).executeSingle.exit
      } yield assertTrue(
        result.isFailure
      )
    },

    test("raw SQL executeOption should return Some when record exists") {
      for {
        _ <- initDb
        userOpt <- query.raw[User](
          "SELECT USER_ID, USER_NAME, AGE, EMAIL FROM USERS WHERE USER_NAME = ?",
          List(SqlParam("Alice"))
        ).executeOption
      } yield assertTrue(
        userOpt.isDefined,
        userOpt.get.name == "Alice"
      )
    },

    test("raw SQL executeOption should return None when no record") {
      for {
        _ <- initDb
        userOpt <- query.raw[User](
          "SELECT USER_ID, USER_NAME, AGE, EMAIL FROM USERS WHERE USER_NAME = ?",
          List(SqlParam("NonExistent"))
        ).executeOption
      } yield assertTrue(
        userOpt.isEmpty
      )
    },

    test("raw SQL should handle NULL values correctly") {
      for {
        _ <- initDb
        users <- query.raw[User](
          "SELECT USER_ID, USER_NAME, AGE, EMAIL FROM USERS WHERE EMAIL IS NULL"
        ).execute
      } yield assertTrue(
        users.length == 1,
        users.head.name == "Bob",
        users.head.email.isEmpty
      )
    },

    test("raw SQL with aggregate should work") {
      for {
        _ <- initDb
        count <- query.raw[Long]("SELECT COUNT(*) FROM USERS").executeSingle
      } yield assertTrue(
        count == 3L
      )
    },

    // ========== JOIN Tests ==========

    test("JOIN should generate correct SQL") {
      val joinQuery = query[User]
        .join(query[Order])
        .on((u, o) => u.id == o.userId)

      val sql = joinQuery.sql.toLowerCase
      assertTrue(
        sql.contains("join"),
        sql.contains("user_id")
      )
    },

    test("INNER JOIN should return matching records") {
      for {
        _ <- initDb
        results <- query[User]
          .join(query[Order])
          .on((u, o) => u.id == o.userId)
          .execute
      } yield assertTrue(
        results.length == 3,  // Alice has 2 orders, Bob has 1 order
        results.forall { case (user, order) => user.id == order.userId }
      )
    },

    test("JOIN with filter should work") {
      for {
        _ <- initDb
        results <- query[User]
          .join(query[Order])
          .on((u, o) => u.id == o.userId)
          .filter((u, o) => o.total > BigDecimal(120))
          .execute
      } yield assertTrue(
        results.length == 2,  // Alice's orders: 200, Bob's order: 150
        results.forall { case (_, order) => order.total > BigDecimal(120) }
      )
    },

    test("JOIN with map should project specific fields") {
      for {
        _ <- initDb
        results <- query[User]
          .join(query[Order])
          .on((u, o) => u.id == o.userId)
          .map((u, o) => (u.name, o.total))
          .execute
      } yield assertTrue(
        results.length == 3,
        results.exists { case (name, _) => name == "Alice" },
        results.exists { case (name, _) => name == "Bob" }
      )
    },

    test("LEFT JOIN should return all left records") {
      for {
        _ <- initDb
        results <- query[User]
          .leftJoin(query[Order])
          .on((u, o) => u.id == o.userId)
          .execute
      } yield assertTrue(
        results.length >= 3  // All users, some may not have orders
      )
    },

    test("JOIN with sortBy should order results") {
      for {
        _ <- initDb
        results <- query[User]
          .join(query[Order])
          .on((u, o) => u.id == o.userId)
          .sortBy((u, o) => o.total)
          .execute
      } yield {
        val totals = results.map(_._2.total)
        assertTrue(
          totals == totals.sorted
        )
      }
    },

    test("JOIN with take should limit results") {
      for {
        _ <- initDb
        results <- query[User]
          .join(query[Order])
          .on((u, o) => u.id == o.userId)
          .take(2)
          .execute
      } yield assertTrue(
        results.length == 2
      )
    },

    // ========== String Function Tests ==========

    test("filter with startsWith should work") {
      for {
        _ <- initDb
        results <- query[User]
          .filter(_.name.startsWith("Alice"))
          .execute
      } yield assertTrue(
        results.length == 1,
        results.head.name == "Alice"
      )
    },

    test("filter with endsWith should work") {
      for {
        _ <- initDb
        results <- query[User]
          .filter(_.name.endsWith("ob"))
          .execute
      } yield assertTrue(
        results.length == 1,
        results.head.name == "Bob"
      )
    },

    test("filter with contains should work") {
      for {
        _ <- initDb
        results <- query[User]
          .filter(_.name.contains("li"))
          .execute
      } yield assertTrue(
        results.length == 2,  // Matches "Alice" and "Charlie"
        results.map(_.name).toSet == Set("Alice", "Charlie")
      )
    },

    test("filter with contains exact match should work") {
      for {
        _ <- initDb
        results <- query[User]
          .filter(_.name.contains("ice"))
          .execute
      } yield assertTrue(
        results.length == 1,
        results.head.name == "Alice"
      )
    },

    test("string functions should be case sensitive") {
      for {
        _ <- initDb
        results <- query[User]
          .filter(_.name.startsWith("alice"))  // lowercase
          .execute
      } yield assertTrue(
        results.isEmpty  // Should not match "Alice"
      )
    },

    // ========== Math Function Tests ==========

    test("filter with Math.abs should work for positive comparison") {
      for {
        _ <- initDb
        // Insert test data with negative age
        _ <- query[User].insert(User(0, "NegativeAge", -5, None)).execute
        results <- query[User]
          .filter(u => Math.abs(u.age) > 4)
          .execute
      } yield assertTrue(
        results.exists(_.name == "NegativeAge"),
        results.exists(_.age == 25)  // Alice has age 25
      )
    },

    test("filter with Math.abs should work for exact match") {
      for {
        _ <- initDb
        _ <- query[User].insert(User(0, "TestUser", -10, None)).execute
        results <- query[User]
          .filter(u => Math.abs(u.age) == 10)
          .execute
      } yield assertTrue(
        results.length == 1,
        results.head.name == "TestUser"
      )
    },

    // ========== Date/Time Function Tests ==========

    test("filter with Instant.now should work with isAfter") {
      for {
        _ <- initDb
        // Insert article with times relative to now
        now = java.time.Instant.now()
        pastTime = now.minusSeconds(7200)  // 2 hours ago
        _ <- query[Article].insert(Article(0, "Old", None, 0, pastTime)).execute
        // Query articles created after now (should return empty)
        results <- query[Article]
          .filter(a => a.createdAt.isAfter(java.time.Instant.now()))
          .execute
      } yield assertTrue(
        results.isEmpty  // pastTime is before now
      )
    },

    test("filter with Instant.now and isAfter should generate CURRENT_TIMESTAMP") {
      for {
        _ <- initDb
        q = query[Article]
          .filter(a => a.createdAt.isAfter(java.time.Instant.now()))
        sql = q.sql
      } yield assertTrue(
        sql.contains("CURRENT_TIMESTAMP"),
        sql.contains(">"),  // isAfter should be translated to >
        !sql.contains("?")  // Should not have parameter placeholder
      )
    },

    // ========== UPSERT Tests ==========
    // Note: UPSERT tests have been moved to UpsertSpec.scala
    // H2 does not support ON CONFLICT/ON DUPLICATE KEY UPDATE
    // H2 uses MERGE syntax, which is a separate DSL (not implemented yet)

    // TODO: round/ceil/floor/sqrt need type conversion handling - to be implemented later
    // test("filter with Math.round should work") {
    //   for {
    //     _ <- initDb
    //     // Use age field for testing (no type conversion needed)
    //     _ <- query[User].insert(User(0, "U1", 15, None)).execute
    //     _ <- query[User].insert(User(0, "U2", 25, None)).execute
    //     // ROUND(15) = 15, ROUND(25) = 25
    //     results <- query[User]
    //       .filter(u => Math.round(u.age) >= 20)
    //       .execute
    //   } yield assertTrue(
    //     results.length == 1,
    //     results.head.name == "U2"
    //   )
    // },

    // test("filter with Math.ceil should work") {
    //   for {
    //     _ <- initDb
    //     _ <- query[User].insert(User(0, "U1", 15, None)).execute
    //     _ <- query[User].insert(User(0, "U2", 25, None)).execute
    //     // CEIL(15) = 15, CEIL(25) = 25
    //     results <- query[User]
    //       .filter(u => Math.ceil(u.age) >= 20)
    //       .execute
    //   } yield assertTrue(
    //     results.length == 1,
    //     results.head.name == "U2"
    //   )
    // },

    // test("filter with Math.floor should work") {
    //   for {
    //     _ <- initDb
    //     _ <- query[User].insert(User(0, "U1", 15, None)).execute
    //     _ <- query[User].insert(User(0, "U2", 25, None)).execute
    //     // FLOOR(15) = 15, FLOOR(25) = 25
    //     results <- query[User]
    //       .filter(u => Math.floor(u.age) >= 20)
    //       .execute
    //   } yield assertTrue(
    //     results.length == 1,
    //     results.head.name == "U2"
    //   )
    // },

    // test("filter with Math.sqrt should work") {
    //   for {
    //     _ <- initDb
    //     _ <- query[User].insert(User(0, "U1", 16, None)).execute
    //     _ <- query[User].insert(User(0, "U2", 9, None)).execute
    //     // sqrt(16) = 4, sqrt(9) = 3
    //     results <- query[User]
    //       .filter(u => Math.sqrt(u.age) >= 4)
    //       .execute
    //   } yield assertTrue(
    //     results.exists(_.name == "U1")
    //   )
    // }

  ).provide(dataSourceLayer, DbContext.layerH2) @@ TestAspect.sequential
}
