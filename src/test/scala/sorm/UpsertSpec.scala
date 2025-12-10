package sorm

import zio.test.*
import zio.test.Assertion.*
import sorm.annotation.{table, column, pk}
import sorm.codec.Decoder
import sorm.dialect.{PostgresDialect, MySQLDialect, SQLiteDialect, H2Dialect, DialectType}
import sorm.connection.DbContext

// Test entity for upsert tests
@table("users")
case class UpsertUser(
  @pk @column("id") id: Long,
  @column("name") name: String,
  @column("age") age: Int,
  @column("email") email: String
) derives Decoder

object UpsertSpec extends ZIOSpecDefault {

  val query = Query.h2

  def spec = suite("Upsert DSL Tests")(
    // ========== PostgreSQL Tests ==========
    suite("PostgreSQL ON CONFLICT")(
      test("ON CONFLICT DO UPDATE - single conflict column") {
        // 类型安全的 DbContext，使得 onConflict 在编译时可用
        given DbContext[DialectType.PostgreSQL] = null.asInstanceOf[DbContext[DialectType.PostgreSQL]]
        given sorm.dialect.Dialect = PostgresDialect

        val action = query[UpsertUser]
          .insert(UpsertUser(1, "Alice", 25, "alice@example.com"))
          .onConflict(u => u.id)
          .doUpdate(u => u.copy(name = "Alice Updated", age = 26))

        val sql = action.sql
        val expected = """INSERT INTO "users" ("id", "name", "age", "email") VALUES (?, ?, ?, ?) ON CONFLICT ("id") DO UPDATE SET "name" = ?, "age" = ?"""

        assertTrue(sql == expected)
      },

      test("ON CONFLICT DO UPDATE - multiple conflict columns") {
        given DbContext[DialectType.PostgreSQL] = null.asInstanceOf[DbContext[DialectType.PostgreSQL]]
        given sorm.dialect.Dialect = PostgresDialect

        val action = query[UpsertUser]
          .insert(UpsertUser(1, "Alice", 25, "alice@example.com"))
          .onConflict(u => (u.id, u.email))
          .doUpdate(u => u.copy(name = "Alice Updated"))

        val sql = action.sql
        val expected = """INSERT INTO "users" ("id", "name", "age", "email") VALUES (?, ?, ?, ?) ON CONFLICT ("id", "email") DO UPDATE SET "name" = ?"""

        assertTrue(sql == expected)
      },

      test("ON CONFLICT DO NOTHING") {
        given DbContext[DialectType.PostgreSQL] = null.asInstanceOf[DbContext[DialectType.PostgreSQL]]
        given sorm.dialect.Dialect = PostgresDialect

        val action = query[UpsertUser]
          .insert(UpsertUser(1, "Alice", 25, "alice@example.com"))
          .onConflict(u => u.id)
          .doNothing

        val sql = action.sql
        val expected = """INSERT INTO "users" ("id", "name", "age", "email") VALUES (?, ?, ?, ?) ON CONFLICT ("id") DO NOTHING"""

        assertTrue(sql == expected)
      },

      test("ON CONFLICT DO UPDATE with RETURNING") {
        given DbContext[DialectType.PostgreSQL] = null.asInstanceOf[DbContext[DialectType.PostgreSQL]]
        given sorm.dialect.Dialect = PostgresDialect

        val action = query[UpsertUser]
          .insert(UpsertUser(1, "Alice", 25, "alice@example.com"))
          .onConflict(u => u.id)
          .doUpdate(u => u.copy(age = 26))
          .returningGenerated(_.id)

        val sql = action.sql
        val expected = """INSERT INTO "users" ("id", "name", "age", "email") VALUES (?, ?, ?, ?) ON CONFLICT ("id") DO UPDATE SET "age" = ? RETURNING "id""""

        assertTrue(sql == expected)
      }
    ),

    // ========== MySQL Tests ==========
    suite("MySQL ON DUPLICATE KEY UPDATE")(
      test("ON DUPLICATE KEY UPDATE - basic") {
        // 类型安全的 DbContext，使得 onDuplicateKeyUpdate 在编译时可用
        given DbContext[DialectType.MySQL] = null.asInstanceOf[DbContext[DialectType.MySQL]]
        given sorm.dialect.Dialect = MySQLDialect

        val action = query[UpsertUser]
          .insert(UpsertUser(1, "Alice", 25, "alice@example.com"))
          .onDuplicateKeyUpdate(u => u.copy(name = "Alice Updated", age = 26))

        val sql = action.sql
        val expected = """INSERT INTO `users` (`id`, `name`, `age`, `email`) VALUES (?, ?, ?, ?) ON DUPLICATE KEY UPDATE `name` = ?, `age` = ?"""

        assertTrue(sql == expected)
      },

      test("ON DUPLICATE KEY UPDATE - partial update") {
        given DbContext[DialectType.MySQL] = null.asInstanceOf[DbContext[DialectType.MySQL]]
        given sorm.dialect.Dialect = MySQLDialect

        val action = query[UpsertUser]
          .insert(UpsertUser(1, "Alice", 25, "alice@example.com"))
          .onDuplicateKeyUpdate(u => u.copy(age = 26))

        val sql = action.sql
        val expected = """INSERT INTO `users` (`id`, `name`, `age`, `email`) VALUES (?, ?, ?, ?) ON DUPLICATE KEY UPDATE `age` = ?"""

        assertTrue(sql == expected)
      }
    ),

    // ========== SQLite Tests ==========
    suite("SQLite ON CONFLICT")(
      test("ON CONFLICT DO UPDATE - single conflict column") {
        given DbContext[DialectType.SQLite] = null.asInstanceOf[DbContext[DialectType.SQLite]]
        given sorm.dialect.Dialect = SQLiteDialect

        val action = query[UpsertUser]
          .insert(UpsertUser(1, "Alice", 25, "alice@example.com"))
          .onConflict(u => u.id)
          .doUpdate(u => u.copy(name = "Alice Updated", age = 26))

        val sql = action.sql
        val expected = """INSERT INTO "users" ("id", "name", "age", "email") VALUES (?, ?, ?, ?) ON CONFLICT ("id") DO UPDATE SET "name" = ?, "age" = ?"""

        assertTrue(sql == expected)
      },

      test("ON CONFLICT DO NOTHING") {
        given DbContext[DialectType.SQLite] = null.asInstanceOf[DbContext[DialectType.SQLite]]
        given sorm.dialect.Dialect = SQLiteDialect

        val action = query[UpsertUser]
          .insert(UpsertUser(1, "Alice", 25, "alice@example.com"))
          .onConflict(u => u.id)
          .doNothing

        val sql = action.sql
        val expected = """INSERT INTO "users" ("id", "name", "age", "email") VALUES (?, ?, ?, ?) ON CONFLICT ("id") DO NOTHING"""

        assertTrue(sql == expected)
      }
    ),

    // ========== Compile-Time Safety Tests (removed runtime error tests) ==========
    // Note: MySQL users cannot call .onConflict - it will not compile
    // Note: PostgreSQL/SQLite users cannot call .onDuplicateKeyUpdate - it will not compile
    // These are now compile-time guarantees, not runtime checks!

    // ========== Batch Insert with Upsert ==========
    suite("Batch Insert with Upsert")(
      test("PostgreSQL - batch insert with ON CONFLICT") {
        given DbContext[DialectType.PostgreSQL] = null.asInstanceOf[DbContext[DialectType.PostgreSQL]]
        given sorm.dialect.Dialect = PostgresDialect

        val users = List(
          UpsertUser(1, "Alice", 25, "alice@example.com"),
          UpsertUser(2, "Bob", 30, "bob@example.com"),
          UpsertUser(3, "Charlie", 35, "charlie@example.com")
        )

        val action = query[UpsertUser]
          .insertAll(users)
          .onConflict(u => u.id)
          .doUpdate(u => u.copy(name = "Updated"))

        val sql = action.sql
        val expected = """INSERT INTO "users" ("id", "name", "age", "email") VALUES (?, ?, ?, ?), (?, ?, ?, ?), (?, ?, ?, ?) ON CONFLICT ("id") DO UPDATE SET "name" = ?"""

        assertTrue(sql == expected)
      },

      test("MySQL - batch insert with ON DUPLICATE KEY UPDATE") {
        given DbContext[DialectType.MySQL] = null.asInstanceOf[DbContext[DialectType.MySQL]]
        given sorm.dialect.Dialect = MySQLDialect

        val users = List(
          UpsertUser(1, "Alice", 25, "alice@example.com"),
          UpsertUser(2, "Bob", 30, "bob@example.com")
        )

        val action = query[UpsertUser]
          .insertAll(users)
          .onDuplicateKeyUpdate(u => u.copy(age = 99))

        val sql = action.sql
        val expected = """INSERT INTO `users` (`id`, `name`, `age`, `email`) VALUES (?, ?, ?, ?), (?, ?, ?, ?) ON DUPLICATE KEY UPDATE `age` = ?"""

        assertTrue(sql == expected)
      }
    )
  )
}
