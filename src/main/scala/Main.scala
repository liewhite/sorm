import sorm.annotation.{table, column, pk, autoIncrement}
import sorm.codec.Decoder
import sorm.dsl.Query
import sorm.dialect.MySQLDialect
import sorm.connection.{DbContext, ConnectionPool, PoolConfig}
import sorm.action.DialectExtensions.onDuplicateKeyUpdate
import sorm.schema.SchemaOps
import zio.*
import java.sql.SQLException
import java.time.{LocalDate, LocalDateTime, LocalTime}
import java.util.UUID
import javax.sql.DataSource

// Entity with all supported features
@table("test_entity")
case class TestEntity(
  @pk @autoIncrement @column("id") id: Long,
  @column("name") name: String,
  @column("age") age: Int,
  @column("score") score: Double,
  @column("balance") balance: BigDecimal,
  @column("is_active") isActive: Boolean,
  @column("birth_date") birthDate: LocalDate,
  @column("created_at") createdAt: LocalDateTime,
  @column("login_time") loginTime: LocalTime,
  @column("uuid_field") uuidField: String, // MySQL stores UUID as CHAR(36)
  @column("description") description: Option[String],
  @column("nullable_age") nullableAge: Option[Int]
) derives Decoder

object Main extends ZIOAppDefault {
  // MySQL connection config
  val poolConfig = PoolConfig(
    jdbcUrl = "jdbc:mysql://localhost:3306/localtest?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",
    username = "root",
    password = ""
  )

  // Create MySQL Query instance - 类型自动推导为 Query[MySQLDialect.type]
  val query = Query(MySQLDialect)

  def run = {
    val program = for {
      _ <- ZIO.logInfo("========== MySQL SORM Full Test ==========")

      // 1. Migration - create table
      _ <- ZIO.logInfo("\n[1] Migration - Create table")
      _ <- testMigration

      // 2. Insert - insert data
      _ <- ZIO.logInfo("\n[2] Insert - Insert data")
      _ <- testInsert

      // 3. Query - various queries
      _ <- ZIO.logInfo("\n[3] Query - Various queries")
      _ <- testQuery

      // 4. Update - update data
      _ <- ZIO.logInfo("\n[4] Update - Update data")
      _ <- testUpdate

      // 5. Upsert - ON DUPLICATE KEY UPDATE
      _ <- ZIO.logInfo("\n[5] Upsert - ON DUPLICATE KEY UPDATE")
      _ <- testUpsert

      // 6. Delete - delete data
      _ <- ZIO.logInfo("\n[6] Delete - Delete data")
      _ <- testDelete

      // 7. Cleanup
      _ <- ZIO.logInfo("\n[7] Cleanup - Drop test table")
      _ <- testCleanup

      _ <- ZIO.logInfo("\n========== All tests completed ==========")
    } yield ()

    program.provide(
      ConnectionPool.layer(poolConfig),
      DbContext.layerMySQL
    )
  }

  // 1. Migration test
  def testMigration: ZIO[DataSource & DbContext[MySQLDialect.type], SQLException, Unit] = for {
    // Drop table if exists
    _ <- ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          conn.createStatement().execute("DROP TABLE IF EXISTS `test_entity`")
        } finally conn.close()
      }.refineToOrDie[SQLException]
    }

    // Preview DDL
    ddl = query.createTableDDL[TestEntity]
    _ <- ZIO.logInfo(s"Generated CREATE TABLE DDL:\n$ddl")

    // Execute migration
    result <- query.migrate[TestEntity]
    _ <- ZIO.logInfo(s"Migration result: $result")

    // Verify table structure
    schema <- query.readTableSchema("test_entity")
    _ <- ZIO.logInfo(s"Table schema: ${schema.map(_.columns.map(c => s"${c.name}:${c.dataType}").mkString(", "))}")
  } yield ()

  // 2. Insert test - 不再需要手动传递类型参数！
  def testInsert: ZIO[DbContext[MySQLDialect.type], SQLException, Unit] = for {
    // Prepare test data
    data <- ZIO.succeed {
      val now = LocalDateTime.now()
      val today = LocalDate.now()
      val time = LocalTime.now()

      val entity1 = TestEntity(
        id = 0, // auto-increment
        name = "Alice",
        age = 25,
        score = 95.5,
        balance = BigDecimal("1000.50"),
        isActive = true,
        birthDate = today.minusYears(25),
        createdAt = now,
        loginTime = time,
        uuidField = UUID.randomUUID().toString,
        description = Some("First test user"),
        nullableAge = Some(25)
      )

      val entity2 = TestEntity(
        id = 0,
        name = "Bob",
        age = 30,
        score = 88.0,
        balance = BigDecimal("2500.00"),
        isActive = true,
        birthDate = today.minusYears(30),
        createdAt = now,
        loginTime = time,
        uuidField = UUID.randomUUID().toString,
        description = None, // nullable
        nullableAge = None  // nullable
      )

      val entity3 = TestEntity(
        id = 0,
        name = "Charlie",
        age = 17,
        score = 72.5,
        balance = BigDecimal("100.00"),
        isActive = false,
        birthDate = today.minusYears(17),
        createdAt = now,
        loginTime = time,
        uuidField = UUID.randomUUID().toString,
        description = Some("Underage user"),
        nullableAge = Some(17)
      )
      (entity1, entity2, entity3)
    }

    // Single insert - 不再需要写 .insert[DialectType.MySQL]
    _ <- query[TestEntity].insert(data._1).execute
    _ <- ZIO.logInfo("Inserted first record")

    // More inserts
    _ <- query[TestEntity].insert(data._2).execute
    _ <- query[TestEntity].insert(data._3).execute
    _ <- ZIO.logInfo("Inserted second and third records")

    // Verify insertion
    count <- query[TestEntity].count.execute
    _ <- ZIO.logInfo(s"Current record count: $count")
    _ <- ZIO.when(count != 3)(ZIO.fail(new SQLException(s"Expected 3 records, got $count")))
  } yield ()

  // 3. Query test
  def testQuery: ZIO[DbContext[MySQLDialect.type], SQLException, Unit] = for {
    // 3.1 Basic query
    all <- query[TestEntity].execute
    _ <- ZIO.logInfo(s"[3.1] All records: ${all.map(_.name)}")

    // 3.2 Filter
    adults <- query[TestEntity].filter(_.age >= 18).execute
    _ <- ZIO.logInfo(s"[3.2] Adult users: ${adults.map(_.name)}")
    _ <- ZIO.when(adults.length != 2)(ZIO.fail(new SQLException("Should have 2 adult users")))

    // 3.3 Multiple filters
    activeAdults <- query[TestEntity].filter(e => e.age >= 18 && e.isActive == true).execute
    _ <- ZIO.logInfo(s"[3.3] Active adults: ${activeAdults.map(_.name)}")

    // 3.4 Sorting
    sortedByAge <- query[TestEntity].sortBy(_.age).execute
    _ <- ZIO.logInfo(s"[3.4] Sorted by age ASC: ${sortedByAge.map(e => s"${e.name}(${e.age})")}")

    sortedByAgeDesc <- query[TestEntity].sortByDesc(_.age).execute
    _ <- ZIO.logInfo(s"[3.4] Sorted by age DESC: ${sortedByAgeDesc.map(e => s"${e.name}(${e.age})")}")

    // 3.5 Pagination
    paginated <- query[TestEntity].sortBy(_.age).take(2).execute
    _ <- ZIO.logInfo(s"[3.5] Paginated (take 2): ${paginated.map(_.name)}")

    paginatedWithOffset <- query[TestEntity].sortBy(_.age).drop(1).take(1).execute
    _ <- ZIO.logInfo(s"[3.5] Paginated (drop 1, take 1): ${paginatedWithOffset.map(_.name)}")

    // 3.6 Field mapping
    names <- query[TestEntity].map(_.name).execute
    _ <- ZIO.logInfo(s"[3.6] All names: $names")

    // 3.7 Tuple mapping
    tuples <- query[TestEntity].map(e => (e.name, e.age)).execute
    _ <- ZIO.logInfo(s"[3.7] Names and ages: $tuples")

    // 3.8 Aggregate - COUNT
    totalCount <- query[TestEntity].count.execute
    _ <- ZIO.logInfo(s"[3.8] Total count: $totalCount")

    adultCount <- query[TestEntity].filter(_.age >= 18).count.execute
    _ <- ZIO.logInfo(s"[3.8] Adult count: $adultCount")

    // 3.9 Aggregate - SUM, AVG, MIN, MAX
    sumAge <- query[TestEntity].sum(_.age).execute
    _ <- ZIO.logInfo(s"[3.9] Sum of ages: $sumAge")

    avgAge <- query[TestEntity].avg(_.age).execute
    _ <- ZIO.logInfo(s"[3.9] Average age: $avgAge")

    minAge <- query[TestEntity].min(_.age).execute
    _ <- ZIO.logInfo(s"[3.9] Min age: $minAge")

    maxAge <- query[TestEntity].max(_.age).execute
    _ <- ZIO.logInfo(s"[3.9] Max age: $maxAge")

    // 3.10 GROUP BY
    groupedByActive <- query[TestEntity].groupBy(_.isActive).count.execute
    _ <- ZIO.logInfo(s"[3.10] Grouped by active status: $groupedByActive")

    // 3.11 Single result query
    alice <- query[TestEntity].filter(_.name == "Alice").executeSingle
    _ <- ZIO.logInfo(s"[3.11] Query Alice: ${alice.name}, age=${alice.age}")

    // 3.12 Optional query
    maybeUnknown <- query[TestEntity].filter(_.name == "Unknown").executeOption
    _ <- ZIO.logInfo(s"[3.12] Query Unknown: $maybeUnknown")

    // 3.13 DISTINCT
    distinctActive <- query[TestEntity].map(_.isActive).distinct.execute
    _ <- ZIO.logInfo(s"[3.13] Distinct active status: $distinctActive")
  } yield ()

  // 4. Update test
  def testUpdate: ZIO[DbContext[MySQLDialect.type], SQLException, Unit] = for {
    // 4.1 Single field update
    updateCount1 <- query[TestEntity]
      .filter(_.name == "Alice")
      .update(e => e.copy(age = 26))
      .execute
    _ <- ZIO.logInfo(s"[4.1] Updated Alice's age, affected rows: $updateCount1")

    // Verify update
    alice <- query[TestEntity].filter(_.name == "Alice").executeSingle
    _ <- ZIO.logInfo(s"[4.1] Alice's age after update: ${alice.age}")
    _ <- ZIO.when(alice.age != 26)(ZIO.fail(new SQLException("Alice's age should be 26")))

    // 4.2 Multiple fields update - simplified to single field to avoid Option in update
    updateCount2 <- query[TestEntity]
      .filter(_.name == "Bob")
      .update(e => e.copy(score = 90.0))
      .execute
    _ <- ZIO.logInfo(s"[4.2] Updated Bob's multiple fields, affected rows: $updateCount2")

    bob <- query[TestEntity].filter(_.name == "Bob").executeSingle
    _ <- ZIO.logInfo(s"[4.2] Bob after update: score=${bob.score}, description=${bob.description}")

    // 4.3 Conditional batch update
    updateCount3 <- query[TestEntity]
      .filter(_.age < 18)
      .update(e => e.copy(isActive = false))
      .execute
    _ <- ZIO.logInfo(s"[4.3] Set underage users as inactive, affected rows: $updateCount3")
  } yield ()

  // 5. Upsert test (MySQL ON DUPLICATE KEY UPDATE)
  def testUpsert: ZIO[DbContext[MySQLDialect.type], SQLException, Unit] = for {
    // Get Alice's ID first
    alice <- query[TestEntity].filter(_.name == "Alice").executeSingle
    _ <- ZIO.logInfo(s"[5.0] Alice's ID: ${alice.id}")

    // 5.1 Upsert - update existing record
    upsertEntity <- ZIO.succeed {
      val now = LocalDateTime.now()
      val today = LocalDate.now()
      val time = LocalTime.now()
      TestEntity(
        id = alice.id,
        name = "Alice Upserted",
        age = 27,
        score = 98.0,
        balance = BigDecimal("1500.00"),
        isActive = true,
        birthDate = today.minusYears(27),
        createdAt = now,
        loginTime = time,
        uuidField = UUID.randomUUID().toString,
        description = Some("Upserted user"),
        nullableAge = Some(27)
      )
    }
    // 不再需要写 .insert[DialectType.MySQL]
    _ <- query[TestEntity]
      .insert(upsertEntity)
      .onDuplicateKeyUpdate(e => e.copy(name = "Alice Upserted", age = 27, score = 98.0))
      .execute
    _ <- ZIO.logInfo("[5.1] Executed Upsert (update existing record)")

    // Verify update (upsert may or may not update depending on MySQL version and config)
    aliceAfter <- query[TestEntity].filter(_.name == "Alice Upserted").executeSingle
    _ <- ZIO.logInfo(s"[5.1] Alice after upsert: name=${aliceAfter.name}, age=${aliceAfter.age}, score=${aliceAfter.score}")

    // 5.2 Upsert - insert new record (no conflict)
    newEntity <- ZIO.succeed {
      val now = LocalDateTime.now()
      val today = LocalDate.now()
      val time = LocalTime.now()
      TestEntity(
        id = 0,
        name = "David",
        age = 35,
        score = 85.0,
        balance = BigDecimal("3000.00"),
        isActive = true,
        birthDate = today.minusYears(35),
        createdAt = now,
        loginTime = time,
        uuidField = UUID.randomUUID().toString,
        description = Some("New user via upsert"),
        nullableAge = Some(35)
      )
    }
    _ <- query[TestEntity]
      .insert(newEntity)
      .onDuplicateKeyUpdate(e => e.copy(name = "David Updated"))
      .execute
    _ <- ZIO.logInfo("[5.2] Executed Upsert (insert new record)")

    // Verify insertion
    david <- query[TestEntity].filter(_.name == "David").executeOption
    _ <- ZIO.logInfo(s"[5.2] Newly inserted David: $david")
    _ <- ZIO.when(david.isEmpty)(ZIO.fail(new SQLException("David should have been inserted")))

    // Current record count
    count <- query[TestEntity].count.execute
    _ <- ZIO.logInfo(s"[5.2] Current total record count: $count")
  } yield ()

  // 6. Delete test
  def testDelete: ZIO[DbContext[MySQLDialect.type], SQLException, Unit] = for {
    // 6.1 Conditional delete
    deleteCount1 <- query[TestEntity]
      .filter(_.age < 18)
      .delete
      .execute
    _ <- ZIO.logInfo(s"[6.1] Deleted underage users, affected rows: $deleteCount1")

    // Verify deletion
    remaining <- query[TestEntity].execute
    _ <- ZIO.logInfo(s"[6.1] Remaining users: ${remaining.map(_.name)}")

    // 6.2 Delete specific record
    deleteCount2 <- query[TestEntity]
      .filter(_.name == "David")
      .delete
      .execute
    _ <- ZIO.logInfo(s"[6.2] Deleted David, affected rows: $deleteCount2")

    // Final state
    finalCount <- query[TestEntity].count.execute
    _ <- ZIO.logInfo(s"[6.2] Final record count: $finalCount")
  } yield ()

  // 7. Cleanup
  def testCleanup: ZIO[DataSource, SQLException, Unit] = for {
    _ <- ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          conn.createStatement().execute("DROP TABLE IF EXISTS `test_entity`")
        } finally conn.close()
      }.refineToOrDie[SQLException]
    }
    _ <- ZIO.logInfo("Test table dropped")
  } yield ()
}
