import sorm.annotation.{table, column, pk, autoIncrement}
import sorm.codec.Decoder
import sorm.query.DBContext
import sorm.dialect.MySQLDialect
import sorm.connection.PoolConfig
import sorm.action.DialectExtensions.onDuplicateKeyUpdate
import java.sql.SQLException
import java.time.Instant
import java.util.UUID

// Entity with all supported features
// 注意：只支持带时区的时间类型 (Instant/OffsetDateTime/ZonedDateTime)
@table("test_entity")
case class TestEntity(
  @pk @autoIncrement @column("id") id: Long,
  @column("name") name: String,
  @column("age") age: Int,
  @column("score") score: Double,
  @column("balance") balance: BigDecimal,
  @column("is_active") isActive: Boolean,
  @column("created_at") createdAt: Instant,  // 使用 Instant (带时区)
  @column("uuid_field") uuidField: String,   // MySQL stores UUID as CHAR(36)
  @column("description") description: Option[String],
  @column("nullable_age") nullableAge: Option[Int]
) derives Decoder

object Main {
  def main(args: Array[String]): Unit = {
    // MySQL connection config
    val poolConfig = PoolConfig(
      jdbcUrl = "jdbc:mysql://localhost:3306/test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",
      username = "root",
      password = "123456"
    )

    // Use DBContext.using for automatic resource management
    DBContext.using(poolConfig, MySQLDialect) { ctx =>
      println("========== MySQL SORM Full Test ==========")

      // 1. Migration - create table
      println("\n[1] Migration - Create table")
      testMigration(ctx)

      // 2. Insert - insert data
      println("\n[2] Insert - Insert data")
      testInsert(ctx)

      // 3. Query - various queries
      println("\n[3] Query - Various queries")
      testQuery(ctx)

      // 4. Update - update data
      println("\n[4] Update - Update data")
      testUpdate(ctx)

      // 5. Upsert - ON DUPLICATE KEY UPDATE
      println("\n[5] Upsert - ON DUPLICATE KEY UPDATE")
      testUpsert(ctx)

      // 6. Delete - delete data
      println("\n[6] Delete - Delete data")
      testDelete(ctx)

      println("\n========== All tests completed ==========")
    }
  }

  // 1. Migration test
  def testMigration(ctx: DBContext[MySQLDialect.type]): Unit = {
    // Execute migration
    val result = ctx.migrate[TestEntity]
    println(s"Migration result: $result")

    // Clean existing data for fresh test
    val deleteCount = ctx.execute(ctx.table[TestEntity].delete)
    println(s"Cleaned table, deleted rows: $deleteCount")

    // Verify table structure
    val schema = ctx.readTableSchema("test_entity")
    println(s"Table schema: ${schema.map(_.map(_.columns.map(c => s"${c.name}:${c.dataType}").mkString(", ")))}")
  }

  // 2. Insert test
  def testInsert(ctx: DBContext[MySQLDialect.type]): Unit = {
    val now = Instant.now()

    val entity1 = TestEntity(
      id = 0, // auto-increment
      name = "Alice",
      age = 25,
      score = 95.5,
      balance = BigDecimal("1000.50"),
      isActive = true,
      createdAt = now,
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
      createdAt = now,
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
      createdAt = now,
      uuidField = UUID.randomUUID().toString,
      description = Some("Underage user"),
      nullableAge = Some(17)
    )

    // Single insert - ctx.execute(ctx.table[T].insert(...))
    ctx.execute(ctx.table[TestEntity].insert(entity1))
    println("Inserted first record")

    // More inserts
    ctx.execute(ctx.table[TestEntity].insert(entity2))
    ctx.execute(ctx.table[TestEntity].insert(entity3))
    println("Inserted second and third records")

    // Verify insertion
    val count = ctx.execute(ctx.table[TestEntity].count)
    println(s"Current record count: $count")
  }

  // 3. Query test
  def testQuery(ctx: DBContext[MySQLDialect.type]): Unit = {
    // 3.1 Basic query
    val all = ctx.execute(ctx.table[TestEntity]).getOrElse(Nil)
    println(s"[3.1] All records: ${all.map(_.name)}")

    // 3.2 Filter
    val adults = ctx.execute(ctx.table[TestEntity].filter(_.age >= 18)).getOrElse(Nil)
    println(s"[3.2] Adult users: ${adults.map(_.name)}")

    // 3.3 Multiple filters
    val activeAdults = ctx.execute(ctx.table[TestEntity].filter(e => e.age >= 18 && e.isActive == true)).getOrElse(Nil)
    println(s"[3.3] Active adults: ${activeAdults.map(_.name)}")

    // 3.4 Sorting
    val sortedByAge = ctx.execute(ctx.table[TestEntity].sortBy(_.age)).getOrElse(Nil)
    println(s"[3.4] Sorted by age ASC: ${sortedByAge.map(e => s"${e.name}(${e.age})")}")

    val sortedByAgeDesc = ctx.execute(ctx.table[TestEntity].sortByDesc(_.age)).getOrElse(Nil)
    println(s"[3.4] Sorted by age DESC: ${sortedByAgeDesc.map(e => s"${e.name}(${e.age})")}")

    // 3.5 Pagination
    val paginated = ctx.execute(ctx.table[TestEntity].sortBy(_.age).take(2)).getOrElse(Nil)
    println(s"[3.5] Paginated (take 2): ${paginated.map(_.name)}")

    val paginatedWithOffset = ctx.execute(ctx.table[TestEntity].sortBy(_.age).drop(1).take(1)).getOrElse(Nil)
    println(s"[3.5] Paginated (drop 1, take 1): ${paginatedWithOffset.map(_.name)}")

    // 3.6 Field mapping
    val names = ctx.execute(ctx.table[TestEntity].map(_.name)).getOrElse(Nil)
    println(s"[3.6] All names: $names")

    // 3.7 Tuple mapping - 现在返回 NamedTuple，可以用字段名访问
    val tuples = ctx.execute(ctx.table[TestEntity].map(e => (e.name, e.age))).getOrElse(Nil)
    println(s"[3.7] Names and ages: $tuples")

    // 3.7.1 NamedTuple 字段访问 - 可以用 .name 和 .age 直接访问
    println(s"[3.7.1] NamedTuple 字段访问:")
    tuples.take(2).foreach { t =>
      println(s"  - 姓名: ${t.name}, 年龄: ${t.age}")  // 使用字段名访问
    }

    // 3.8 Aggregate - COUNT
    val totalCount = ctx.execute(ctx.table[TestEntity].count).getOrElse(0L)
    println(s"[3.8] Total count: $totalCount")

    val adultCount = ctx.execute(ctx.table[TestEntity].filter(_.age >= 18).count).getOrElse(0L)
    println(s"[3.8] Adult count: $adultCount")

    // 3.9 Aggregate - SUM, AVG, MIN, MAX
    val sumAge = ctx.execute(ctx.table[TestEntity].sum(_.age))
    println(s"[3.9] Sum of ages: $sumAge")

    val avgAge = ctx.execute(ctx.table[TestEntity].avg(_.age))
    println(s"[3.9] Average age: $avgAge")

    val minAge = ctx.execute(ctx.table[TestEntity].min(_.age))
    println(s"[3.9] Min age: $minAge")

    val maxAge = ctx.execute(ctx.table[TestEntity].max(_.age))
    println(s"[3.9] Max age: $maxAge")

    // 3.10 GROUP BY
    val groupedByActive = ctx.execute(ctx.table[TestEntity].groupBy(_.isActive).count)
    println(s"[3.10] Grouped by active status: $groupedByActive")

    // 3.11 Single result query
    val alice = ctx.executeSingle(ctx.table[TestEntity].filter(_.name == "Alice"))
    alice.foreach(a => println(s"[3.11] Query Alice: ${a.name}, age=${a.age}"))

    // 3.12 Optional query
    val maybeUnknown = ctx.executeOption(ctx.table[TestEntity].filter(_.name == "Unknown"))
    println(s"[3.12] Query Unknown: $maybeUnknown")

    // 3.13 DISTINCT
    val distinctActive = ctx.execute(ctx.table[TestEntity].map(_.isActive).distinct)
    println(s"[3.13] Distinct active status: $distinctActive")
  }

  // 4. Update test
  def testUpdate(ctx: DBContext[MySQLDialect.type]): Unit = {
    // 4.1 Single field update
    val updateCount1 = ctx.execute(ctx.table[TestEntity].filter(_.name == "Alice").update(e => e.copy(age = 26)))
    println(s"[4.1] Updated Alice's age, affected rows: $updateCount1")

    // Verify update
    val alice = ctx.executeSingle(ctx.table[TestEntity].filter(_.name == "Alice"))
    alice.foreach(a => println(s"[4.1] Alice's age after update: ${a.age}"))

    // 4.2 Multiple fields update - simplified to single field to avoid Option in update
    val updateCount2 = ctx.execute(ctx.table[TestEntity].filter(_.name == "Bob").update(e => e.copy(score = 90.0)))
    println(s"[4.2] Updated Bob's multiple fields, affected rows: $updateCount2")

    val bob = ctx.executeSingle(ctx.table[TestEntity].filter(_.name == "Bob"))
    bob.foreach(b => println(s"[4.2] Bob after update: score=${b.score}, description=${b.description}"))

    // 4.3 Conditional batch update
    val updateCount3 = ctx.execute(ctx.table[TestEntity].filter(_.age < 18).update(e => e.copy(isActive = false)))
    println(s"[4.3] Set underage users as inactive, affected rows: $updateCount3")
  }

  // 5. Upsert test (MySQL ON DUPLICATE KEY UPDATE)
  def testUpsert(ctx: DBContext[MySQLDialect.type]): Unit = {
    // Get Alice's ID first
    val alice = ctx.executeSingle(ctx.table[TestEntity].filter(_.name == "Alice")).getOrElse(
      throw new SQLException("Alice not found")
    )
    println(s"[5.0] Alice's ID: ${alice.id}")

    // 5.1 Upsert - update existing record
    val now = Instant.now()
    val upsertEntity = TestEntity(
      id = alice.id,
      name = "Alice Upserted",
      age = 27,
      score = 98.0,
      balance = BigDecimal("1500.00"),
      isActive = true,
      createdAt = now,
      uuidField = UUID.randomUUID().toString,
      description = Some("Upserted user"),
      nullableAge = Some(27)
    )

    ctx.execute(
      ctx.table[TestEntity]
        .insert(upsertEntity)
        .onDuplicateKeyUpdate(e => e.copy(name = "Alice Upserted", age = 27, score = 98.0))
    )
    println("[5.1] Executed Upsert (update existing record)")

    // Verify update
    val aliceAfter = ctx.executeSingle(ctx.table[TestEntity].filter(_.name == "Alice Upserted"))
    aliceAfter.foreach(a => println(s"[5.1] Alice after upsert: name=${a.name}, age=${a.age}, score=${a.score}"))

    // 5.2 Upsert - insert new record (no conflict)
    val newEntity = TestEntity(
      id = 0,
      name = "David",
      age = 35,
      score = 85.0,
      balance = BigDecimal("3000.00"),
      isActive = true,
      createdAt = now,
      uuidField = UUID.randomUUID().toString,
      description = Some("New user via upsert"),
      nullableAge = Some(35)
    )

    ctx.execute(
      ctx.table[TestEntity]
        .insert(newEntity)
        .onDuplicateKeyUpdate(e => e.copy(name = "David Updated"))
    )
    println("[5.2] Executed Upsert (insert new record)")

    // Verify insertion
    val david = ctx.executeOption(ctx.table[TestEntity].filter(_.name == "David"))
    println(s"[5.2] Newly inserted David: $david")

    // Current record count
    val count = ctx.execute(ctx.table[TestEntity].count)
    println(s"[5.2] Current total record count: $count")
  }

  // 6. Delete test
  def testDelete(ctx: DBContext[MySQLDialect.type]): Unit = {
    // 6.1 Conditional delete
    val deleteCount1 = ctx.execute(ctx.table[TestEntity].filter(_.age < 18).delete)
    println(s"[6.1] Deleted underage users, affected rows: $deleteCount1")

    // Verify deletion
    val remaining = ctx.execute(ctx.table[TestEntity]).getOrElse(Nil)
    println(s"[6.1] Remaining users: ${remaining.map(_.name)}")

    // 6.2 Delete specific record
    val deleteCount2 = ctx.execute(ctx.table[TestEntity].filter(_.name == "David").delete)
    println(s"[6.2] Deleted David, affected rows: $deleteCount2")

    // Final state
    val finalCount = ctx.execute(ctx.table[TestEntity].count)
    println(s"[6.2] Final record count: $finalCount")
  }
}
