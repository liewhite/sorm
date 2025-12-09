package sorm

import zio.test.*
import zio.test.Assertion.*
import sorm.ast.*
import sorm.dialect.{H2Dialect, RenderedSQL}

object AstRenderSpec extends ZIOSpecDefault {

  val dialect = H2Dialect

  override def spec = suite("AstRenderSpec")(
    suite("SELECT rendering")(
      test("simple select all columns") {
        val stmt = SelectStmt(
          columns = List(AllColumns()),
          from = TableRef("users")
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(
          rendered.sql == """SELECT * FROM "users"""",
          rendered.params.isEmpty
        )
      },

      test("select specific columns") {
        val stmt = SelectStmt(
          columns = List(
            ExprColumn(ColumnRef("id")),
            ExprColumn(ColumnRef("name")),
            ExprColumn(ColumnRef("age"))
          ),
          from = TableRef("users")
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(
          rendered.sql == """SELECT "id", "name", "age" FROM "users"""",
          rendered.params.isEmpty
        )
      },

      test("select with column alias") {
        val stmt = SelectStmt(
          columns = List(
            ExprColumn(ColumnRef("user_name"), Some("name"))
          ),
          from = TableRef("users")
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(
          rendered.sql == """SELECT "user_name" AS "name" FROM "users""""
        )
      },

      test("select distinct") {
        val stmt = SelectStmt(
          columns = List(ExprColumn(ColumnRef("name"))),
          from = TableRef("users"),
          distinct = true
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(
          rendered.sql == """SELECT DISTINCT "name" FROM "users""""
        )
      },

      test("select with where equals") {
        val stmt = SelectStmt(
          columns = List(AllColumns()),
          from = TableRef("users"),
          where = Some(BinaryOp(
            ColumnRef("age"),
            BinaryOperator.Gt,
            Literal(18)
          ))
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(
          rendered.sql == """SELECT * FROM "users" WHERE ("age" > ?)""",
          rendered.params == List(18)
        )
      },

      test("select with compound where") {
        val stmt = SelectStmt(
          columns = List(AllColumns()),
          from = TableRef("users"),
          where = Some(BinaryOp(
            BinaryOp(ColumnRef("age"), BinaryOperator.Ge, Literal(18)),
            BinaryOperator.And,
            BinaryOp(ColumnRef("age"), BinaryOperator.Lt, Literal(65))
          ))
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(
          rendered.sql == """SELECT * FROM "users" WHERE (("age" >= ?) AND ("age" < ?))""",
          rendered.params == List(18, 65)
        )
      },

      test("select with order by") {
        val stmt = SelectStmt(
          columns = List(AllColumns()),
          from = TableRef("users"),
          orderBy = List(OrderByClause(ColumnRef("age"), SortDirection.Desc))
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(
          rendered.sql == """SELECT * FROM "users" ORDER BY "age" DESC"""
        )
      },

      test("select with order by nulls first") {
        val stmt = SelectStmt(
          columns = List(AllColumns()),
          from = TableRef("users"),
          orderBy = List(OrderByClause(
            ColumnRef("email"),
            SortDirection.Asc,
            NullsHandling.NullsFirst
          ))
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(
          rendered.sql == """SELECT * FROM "users" ORDER BY "email" ASC NULLS FIRST"""
        )
      },

      test("select with limit and offset") {
        val stmt = SelectStmt(
          columns = List(AllColumns()),
          from = TableRef("users"),
          limit = Some(10),
          offset = Some(20)
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(
          rendered.sql == """SELECT * FROM "users" LIMIT 10 OFFSET 20"""
        )
      },

      test("select with group by") {
        val stmt = SelectStmt(
          columns = List(
            ExprColumn(ColumnRef("department")),
            ExprColumn(Count())
          ),
          from = TableRef("employees"),
          groupBy = List(ColumnRef("department"))
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(
          rendered.sql == """SELECT "department", COUNT(*) FROM "employees" GROUP BY "department""""
        )
      },

      test("select with group by and having") {
        val stmt = SelectStmt(
          columns = List(
            ExprColumn(ColumnRef("department")),
            ExprColumn(Count(), Some("cnt"))
          ),
          from = TableRef("employees"),
          groupBy = List(ColumnRef("department")),
          having = Some(BinaryOp(Count(), BinaryOperator.Gt, Literal(5)))
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(
          rendered.sql == """SELECT "department", COUNT(*) AS "cnt" FROM "employees" GROUP BY "department" HAVING (COUNT(*) > ?)""",
          rendered.params == List(5)
        )
      },

      test("select with aggregates") {
        val stmt = SelectStmt(
          columns = List(
            ExprColumn(Count()),
            ExprColumn(Sum(ColumnRef("salary"))),
            ExprColumn(Avg(ColumnRef("salary"))),
            ExprColumn(Min(ColumnRef("salary"))),
            ExprColumn(Max(ColumnRef("salary")))
          ),
          from = TableRef("employees")
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(
          rendered.sql == """SELECT COUNT(*), SUM("salary"), AVG("salary"), MIN("salary"), MAX("salary") FROM "employees""""
        )
      }
    ),

    suite("INSERT rendering")(
      test("simple insert") {
        val stmt = InsertStmt(
          table = "users",
          columns = List("name", "age"),
          values = List(List(Literal("Alice"), Literal(25)))
        )
        val rendered = dialect.renderInsert(stmt)
        assertTrue(
          rendered.sql == """INSERT INTO "users" ("name", "age") VALUES (?, ?)""",
          rendered.params == List("Alice", 25)
        )
      },

      test("batch insert") {
        val stmt = InsertStmt(
          table = "users",
          columns = List("name", "age"),
          values = List(
            List(Literal("Alice"), Literal(25)),
            List(Literal("Bob"), Literal(30)),
            List(Literal("Charlie"), Literal(17))
          )
        )
        val rendered = dialect.renderInsert(stmt)
        assertTrue(
          rendered.sql == """INSERT INTO "users" ("name", "age") VALUES (?, ?), (?, ?), (?, ?)""",
          rendered.params == List("Alice", 25, "Bob", 30, "Charlie", 17)
        )
      }
    ),

    suite("UPDATE rendering")(
      test("simple update") {
        val stmt = UpdateStmt(
          table = "users",
          assignments = List(
            ("age", Literal(26))
          ),
          where = Some(BinaryOp(ColumnRef("name"), BinaryOperator.Eq, Literal("Alice")))
        )
        val rendered = dialect.renderUpdate(stmt)
        assertTrue(
          rendered.sql == """UPDATE "users" SET "age" = ? WHERE ("name" = ?)""",
          rendered.params == List(26, "Alice")
        )
      },

      test("update multiple columns") {
        val stmt = UpdateStmt(
          table = "users",
          assignments = List(
            ("name", Literal("Alice2")),
            ("age", Literal(26))
          ),
          where = Some(BinaryOp(ColumnRef("id"), BinaryOperator.Eq, Literal(1)))
        )
        val rendered = dialect.renderUpdate(stmt)
        assertTrue(
          rendered.sql == """UPDATE "users" SET "name" = ?, "age" = ? WHERE ("id" = ?)""",
          rendered.params == List("Alice2", 26, 1)
        )
      },

      test("update all rows") {
        val stmt = UpdateStmt(
          table = "users",
          assignments = List(("status", Literal("active")))
        )
        val rendered = dialect.renderUpdate(stmt)
        assertTrue(
          rendered.sql == """UPDATE "users" SET "status" = ?""",
          rendered.params == List("active")
        )
      }
    ),

    suite("DELETE rendering")(
      test("simple delete") {
        val stmt = DeleteStmt(
          table = "users",
          where = Some(BinaryOp(ColumnRef("id"), BinaryOperator.Eq, Literal(1)))
        )
        val rendered = dialect.renderDelete(stmt)
        assertTrue(
          rendered.sql == """DELETE FROM "users" WHERE ("id" = ?)""",
          rendered.params == List(1)
        )
      },

      test("delete all rows") {
        val stmt = DeleteStmt(table = "users")
        val rendered = dialect.renderDelete(stmt)
        assertTrue(
          rendered.sql == """DELETE FROM "users"""",
          rendered.params.isEmpty
        )
      }
    ),

    suite("CREATE TABLE rendering")(
      test("simple create table") {
        val stmt = CreateTableStmt(
          table = "users",
          columns = List(
            ColumnDef("id", DataType.BigInt, nullable = false, autoIncrement = true),
            ColumnDef("name", DataType.Varchar(255), nullable = false),
            ColumnDef("age", DataType.Integer),
            ColumnDef("email", DataType.Varchar(255))
          ),
          primaryKey = Some(List("id"))
        )
        val rendered = dialect.renderCreateTable(stmt)
        assertTrue(
          rendered.sql.contains("CREATE TABLE"),
          rendered.sql.contains(""""users""""),
          rendered.sql.contains(""""id" BIGINT NOT NULL AUTO_INCREMENT"""),
          rendered.sql.contains(""""name" VARCHAR(255) NOT NULL"""),
          rendered.sql.contains(""""age" INTEGER"""),
          rendered.sql.contains("PRIMARY KEY")
        )
      },

      test("create table if not exists") {
        val stmt = CreateTableStmt(
          table = "users",
          columns = List(ColumnDef("id", DataType.Integer)),
          ifNotExists = true
        )
        val rendered = dialect.renderCreateTable(stmt)
        assertTrue(
          rendered.sql.contains("CREATE TABLE IF NOT EXISTS")
        )
      }
    ),

    suite("RenderedSQL utilities")(
      test("inlinedSQL should replace placeholders") {
        val rendered = RenderedSQL(
          "SELECT * FROM users WHERE age > ? AND name = ?",
          List(18, "Alice")
        )
        val inlined = rendered.inlinedSQL
        assertTrue(
          inlined == "SELECT * FROM users WHERE age > 18 AND name = 'Alice'"
        )
      },

      test("inlinedSQL should handle null") {
        val rendered = RenderedSQL(
          "UPDATE users SET email = ? WHERE id = ?",
          List(null, 1)
        )
        val inlined = rendered.inlinedSQL
        assertTrue(
          inlined == "UPDATE users SET email = NULL WHERE id = 1"
        )
      },

      test("inlinedSQL should escape quotes in strings") {
        val rendered = RenderedSQL(
          "INSERT INTO comments (text) VALUES (?)",
          List("It's a test")
        )
        val inlined = rendered.inlinedSQL
        assertTrue(
          inlined == "INSERT INTO comments (text) VALUES ('It''s a test')"
        )
      }
    ),

    suite("Feature detection")(
      test("SelectStmt with limit requires LimitOffset feature") {
        val stmt = SelectStmt(
          columns = List(AllColumns()),
          from = TableRef("users"),
          limit = Some(10)
        )
        assertTrue(
          stmt.requiredFeatures.contains(Feature.LimitOffset)
        )
      },

      test("SelectStmt with nulls first requires NullsFirstLast feature") {
        val stmt = SelectStmt(
          columns = List(AllColumns()),
          from = TableRef("users"),
          orderBy = List(OrderByClause(ColumnRef("name"), nullsHandling = NullsHandling.NullsFirst))
        )
        assertTrue(
          stmt.requiredFeatures.contains(Feature.NullsFirstLast)
        )
      },

      test("InsertStmt with returning requires Returning feature") {
        val stmt = InsertStmt(
          table = "users",
          columns = List("name"),
          values = List(List(Literal("Alice"))),
          returning = Some(List("id"))
        )
        assertTrue(
          stmt.requiredFeatures.contains(Feature.Returning)
        )
      },

      test("H2Dialect supports required features") {
        val stmt = SelectStmt(
          columns = List(AllColumns()),
          from = TableRef("users"),
          limit = Some(10),
          orderBy = List(OrderByClause(ColumnRef("name"), nullsHandling = NullsHandling.NullsFirst))
        )
        assertTrue(
          H2Dialect.canExecute(stmt).isRight
        )
      }
    )
  )
}
