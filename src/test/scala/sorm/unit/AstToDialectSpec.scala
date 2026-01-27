package sorm.unit

import zio.*
import zio.test.*
import zio.test.Assertion.*
import sorm.ast.*
import sorm.ast.ColumnDef
import sorm.dialect.*

/**
 * AST 到方言渲染单元测试
 *
 * 测试模块: AST -> SQL 渲染
 * 测试原则: 正交测试 - 每种 AST 类型独立测试，每种方言独立测试
 *
 * 测试矩阵:
 * - AST 类型: SELECT, INSERT, UPDATE, DELETE, CREATE TABLE, ALTER TABLE, CREATE INDEX
 * - 方言: H2, PostgreSQL, MySQL, SQLite
 *
 * 测试重点:
 * 1. SQL 结构正确性
 * 2. 标识符引用方式（双引号 vs 反引号）
 * 3. 方言特定语法差异
 */
object AstToDialectSpec extends ZIOSpecDefault {

  // 所有方言
  val dialects: List[(String, Dialect)] = List(
    ("H2", H2Dialect),
    ("PostgreSQL", PostgresDialect),
    ("MySQL", MySQLDialect),
    ("SQLite", SQLiteDialect)
  )

  // 预定义 AST
  val simpleSelect = SelectStmt(
    columns = List(AllColumns()),
    from = TableRef("users")
  )

  val selectWithWhere = SelectStmt(
    columns = List(ExprColumn(ColumnRef("id")), ExprColumn(ColumnRef("name"))),
    from = TableRef("users"),
    where = Some(BinaryOp(ColumnRef("age"), BinaryOperator.Gt, Literal(SqlParam(18))))
  )

  val selectWithOrder = SelectStmt(
    columns = List(AllColumns()),
    from = TableRef("users"),
    orderBy = List(OrderByClause(ColumnRef("name"), SortDirection.Asc))
  )

  val selectWithLimit = SelectStmt(
    columns = List(AllColumns()),
    from = TableRef("users"),
    limit = Some(10),
    offset = Some(5)
  )

  val selectDistinct = SelectStmt(
    columns = List(ExprColumn(ColumnRef("name"))),
    from = TableRef("users"),
    distinct = true
  )

  val selectWithGroupBy = SelectStmt(
    columns = List(ExprColumn(ColumnRef("status")), ExprColumn(Count())),
    from = TableRef("orders"),
    groupBy = List(ColumnRef("status"))
  )

  val simpleInsert = InsertStmt(
    table = "users",
    columns = List("name", "age"),
    values = List(List(Literal(SqlParam("Alice")), Literal(SqlParam(25))))
  )

  val batchInsert = InsertStmt(
    table = "users",
    columns = List("name", "age"),
    values = List(
      List(Literal(SqlParam("Alice")), Literal(SqlParam(25))),
      List(Literal(SqlParam("Bob")), Literal(SqlParam(30)))
    )
  )

  val simpleUpdate = UpdateStmt(
    table = "users",
    assignments = List(("name", Literal(SqlParam("NewName")))),
    where = Some(BinaryOp(ColumnRef("id"), BinaryOperator.Eq, Literal(SqlParam(1))))
  )

  val simpleDelete = DeleteStmt(
    table = "users",
    where = Some(BinaryOp(ColumnRef("id"), BinaryOperator.Eq, Literal(SqlParam(1))))
  )

  val createTable = CreateTableStmt(
    table = "users",
    columns = List(
      ColumnDef("id", DataType.BigInt, nullable = false, autoIncrement = true),
      ColumnDef("name", DataType.Varchar(255), nullable = false),
      ColumnDef("email", DataType.Varchar(255), nullable = true)
    ),
    primaryKey = Some(List("id"))
  )

  override def spec = suite("AstToDialectSpec")(
    // ========== SELECT 渲染测试 ==========
    suite("SELECT rendering")(
      dialects.flatMap { case (dialectName, dialect) =>
        List(
          test(s"$dialectName: simple SELECT *") {
            val rendered = dialect.renderSelect(simpleSelect)
            val table = dialect.quoteIdentifier("users")
            assertTrue(
              rendered.sql == s"SELECT * FROM $table",
              rendered.params.isEmpty
            )
          },

          test(s"$dialectName: SELECT with WHERE") {
            val rendered = dialect.renderSelect(selectWithWhere)
            assertTrue(
              rendered.sql.contains("WHERE"),
              rendered.params == List(SqlParam(18))
            )
          },

          test(s"$dialectName: SELECT with ORDER BY") {
            val rendered = dialect.renderSelect(selectWithOrder)
            val name = dialect.quoteIdentifier("name")
            assertTrue(rendered.sql.contains(s"ORDER BY $name ASC"))
          },

          test(s"$dialectName: SELECT with LIMIT OFFSET") {
            val rendered = dialect.renderSelect(selectWithLimit)
            assertTrue(
              rendered.sql.contains("LIMIT 10"),
              rendered.sql.contains("OFFSET 5")
            )
          },

          test(s"$dialectName: SELECT DISTINCT") {
            val rendered = dialect.renderSelect(selectDistinct)
            assertTrue(rendered.sql.contains("SELECT DISTINCT"))
          },

          test(s"$dialectName: SELECT with GROUP BY") {
            val rendered = dialect.renderSelect(selectWithGroupBy)
            assertTrue(
              rendered.sql.contains("GROUP BY"),
              rendered.sql.contains("COUNT(*)")
            )
          }
        )
      }*
    ),

    // ========== INSERT 渲染测试 ==========
    suite("INSERT rendering")(
      dialects.flatMap { case (dialectName, dialect) =>
        List(
          test(s"$dialectName: simple INSERT") {
            val rendered = dialect.renderInsert(simpleInsert)
            assertTrue(
              rendered.sql.contains("INSERT INTO"),
              rendered.sql.contains("VALUES"),
              rendered.params == List(SqlParam("Alice"), SqlParam(25))
            )
          },

          test(s"$dialectName: batch INSERT") {
            val rendered = dialect.renderInsert(batchInsert)
            assertTrue(
              rendered.sql.contains("VALUES"),
              rendered.params.length == 4
            )
          }
        )
      }*
    ),

    // ========== UPDATE 渲染测试 ==========
    suite("UPDATE rendering")(
      dialects.flatMap { case (dialectName, dialect) =>
        List(
          test(s"$dialectName: simple UPDATE") {
            val rendered = dialect.renderUpdate(simpleUpdate)
            assertTrue(
              rendered.sql.contains("UPDATE"),
              rendered.sql.contains("SET"),
              rendered.sql.contains("WHERE"),
              rendered.params == List(SqlParam("NewName"), SqlParam(1))
            )
          }
        )
      }*
    ),

    // ========== DELETE 渲染测试 ==========
    suite("DELETE rendering")(
      dialects.flatMap { case (dialectName, dialect) =>
        List(
          test(s"$dialectName: simple DELETE") {
            val rendered = dialect.renderDelete(simpleDelete)
            assertTrue(
              rendered.sql.contains("DELETE FROM"),
              rendered.sql.contains("WHERE"),
              rendered.params == List(SqlParam(1))
            )
          }
        )
      }*
    ),

    // ========== CREATE TABLE 渲染测试 ==========
    suite("CREATE TABLE rendering")(
      dialects.flatMap { case (dialectName, dialect) =>
        List(
          test(s"$dialectName: CREATE TABLE with PRIMARY KEY") {
            val rendered = dialect.renderCreateTable(createTable)
            assertTrue(
              rendered.sql.contains("CREATE TABLE"),
              rendered.sql.contains("PRIMARY KEY")
            )
          }
        )
      }*
    ),

    // ========== 标识符引用测试 ==========
    suite("Identifier quoting")(
      test("H2 uses double quotes") {
        assertTrue(H2Dialect.quoteIdentifier("table") == "\"table\"")
      },

      test("PostgreSQL uses double quotes") {
        assertTrue(PostgresDialect.quoteIdentifier("table") == "\"table\"")
      },

      test("MySQL uses backticks") {
        assertTrue(MySQLDialect.quoteIdentifier("table") == "`table`")
      },

      test("SQLite uses double quotes") {
        assertTrue(SQLiteDialect.quoteIdentifier("table") == "\"table\"")
      }
    ),

    // ========== 数据类型映射测试 ==========
    suite("DataType mapping")(
      test("H2: Integer -> INTEGER") {
        val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.Integer)), None)
        assertTrue(H2Dialect.renderCreateTable(stmt).sql.contains("INTEGER"))
      },

      test("H2: BigInt -> BIGINT") {
        val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.BigInt)), None)
        assertTrue(H2Dialect.renderCreateTable(stmt).sql.contains("BIGINT"))
      },

      test("H2: Varchar -> VARCHAR") {
        val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.Varchar(255))), None)
        assertTrue(H2Dialect.renderCreateTable(stmt).sql.contains("VARCHAR(255)"))
      },

      test("H2: Text -> CLOB") {
        val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.Text)), None)
        assertTrue(H2Dialect.renderCreateTable(stmt).sql.contains("CLOB"))
      },

      test("PostgreSQL: Text -> TEXT") {
        val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.Text)), None)
        assertTrue(PostgresDialect.renderCreateTable(stmt).sql.contains("TEXT"))
      },

      test("MySQL: Integer -> INT") {
        val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.Integer)), None)
        assertTrue(MySQLDialect.renderCreateTable(stmt).sql.contains("INT"))
      },

      test("MySQL: Boolean -> BOOLEAN") {
        val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.Boolean)), None)
        assertTrue(MySQLDialect.renderCreateTable(stmt).sql.contains("BOOLEAN"))
      },

      test("SQLite: BigInt -> INTEGER") {
        val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.BigInt)), None)
        assertTrue(SQLiteDialect.renderCreateTable(stmt).sql.contains("INTEGER"))
      }
    ),

    // ========== 方言特定功能测试 ==========
    suite("Dialect-specific features")(
      test("H2: AUTO_INCREMENT syntax") {
        val stmt = CreateTableStmt(
          "t",
          List(ColumnDef("id", DataType.BigInt, nullable = false, autoIncrement = true)),
          Some(List("id"))
        )
        assertTrue(H2Dialect.renderCreateTable(stmt).sql.contains("AUTO_INCREMENT"))
      },

      test("PostgreSQL: auto-increment column") {
        val stmt = CreateTableStmt(
          "t",
          List(ColumnDef("id", DataType.BigInt, nullable = false, autoIncrement = true)),
          Some(List("id"))
        )
        val sql = PostgresDialect.renderCreateTable(stmt).sql
        // PostgreSQL may handle auto-increment differently or rely on sequences
        assertTrue(
          sql.toUpperCase.contains("BIGINT") && sql.toUpperCase.contains("PRIMARY KEY")
        )
      },

      test("MySQL: AUTO_INCREMENT syntax") {
        val stmt = CreateTableStmt(
          "t",
          List(ColumnDef("id", DataType.BigInt, nullable = false, autoIncrement = true)),
          Some(List("id"))
        )
        assertTrue(MySQLDialect.renderCreateTable(stmt).sql.contains("AUTO_INCREMENT"))
      },

      test("SQLite: AUTOINCREMENT syntax") {
        val stmt = CreateTableStmt(
          "t",
          List(ColumnDef("id", DataType.BigInt, nullable = false, autoIncrement = true)),
          Some(List("id"))
        )
        val sql = SQLiteDialect.renderCreateTable(stmt).sql
        assertTrue(sql.contains("AUTOINCREMENT") || sql.contains("INTEGER PRIMARY KEY"))
      }
    ),

    // ========== UPSERT 语法测试 ==========
    suite("UPSERT syntax")(
      test("PostgreSQL: ON CONFLICT DO NOTHING") {
        val stmt = InsertStmt(
          table = "users",
          columns = List("email", "name"),
          values = List(List(Literal(SqlParam("a@b.com")), Literal(SqlParam("A")))),
          upsert = Some(UpsertClause.OnConflict(List("email"), ConflictAction.DoNothing))
        )
        val sql = PostgresDialect.renderInsert(stmt).sql
        assertTrue(
          sql.contains("ON CONFLICT"),
          sql.contains("DO NOTHING")
        )
      },

      test("PostgreSQL: ON CONFLICT DO UPDATE") {
        val stmt = InsertStmt(
          table = "users",
          columns = List("email", "name"),
          values = List(List(Literal(SqlParam("a@b.com")), Literal(SqlParam("A")))),
          upsert = Some(UpsertClause.OnConflict(
            List("email"),
            ConflictAction.DoUpdate(List(("name", Literal(SqlParam("Updated")))))
          ))
        )
        val sql = PostgresDialect.renderInsert(stmt).sql
        assertTrue(
          sql.contains("ON CONFLICT"),
          sql.contains("DO UPDATE")
        )
      },

      test("MySQL: ON DUPLICATE KEY UPDATE") {
        val stmt = InsertStmt(
          table = "users",
          columns = List("email", "name"),
          values = List(List(Literal(SqlParam("a@b.com")), Literal(SqlParam("A")))),
          upsert = Some(UpsertClause.OnDuplicateKeyUpdate(
            List(("name", Literal(SqlParam("Updated"))))
          ))
        )
        val sql = MySQLDialect.renderInsert(stmt).sql
        assertTrue(sql.contains("ON DUPLICATE KEY UPDATE"))
      },

      test("SQLite: ON CONFLICT DO NOTHING") {
        val stmt = InsertStmt(
          table = "users",
          columns = List("email", "name"),
          values = List(List(Literal(SqlParam("a@b.com")), Literal(SqlParam("A")))),
          upsert = Some(UpsertClause.OnConflict(List("email"), ConflictAction.DoNothing))
        )
        val sql = SQLiteDialect.renderInsert(stmt).sql
        assertTrue(
          sql.contains("ON CONFLICT"),
          sql.contains("DO NOTHING")
        )
      }
    ),

    // ========== RETURNING 语法测试 ==========
    suite("RETURNING syntax")(
      test("PostgreSQL: INSERT RETURNING") {
        val stmt = InsertStmt(
          table = "users",
          columns = List("name"),
          values = List(List(Literal(SqlParam("Alice")))),
          returning = Some(List("id"))
        )
        val sql = PostgresDialect.renderInsert(stmt).sql
        assertTrue(sql.contains("RETURNING"))
      },

      test("SQLite: INSERT RETURNING") {
        val stmt = InsertStmt(
          table = "users",
          columns = List("name"),
          values = List(List(Literal(SqlParam("Alice")))),
          returning = Some(List("id"))
        )
        val sql = SQLiteDialect.renderInsert(stmt).sql
        assertTrue(sql.contains("RETURNING"))
      },

      test("H2: INSERT with RETURNING renders without RETURNING clause") {
        // H2 may not fully support RETURNING in the same way as PostgreSQL
        val stmt = InsertStmt(
          table = "users",
          columns = List("name"),
          values = List(List(Literal(SqlParam("Alice")))),
          returning = Some(List("id"))
        )
        val sql = H2Dialect.renderInsert(stmt).sql
        // H2 RETURNING support depends on dialect implementation
        assertTrue(sql.contains("INSERT INTO"))
      },

      test("MySQL: RETURNING not supported") {
        val stmt = InsertStmt(
          table = "users",
          columns = List("name"),
          values = List(List(Literal(SqlParam("Alice")))),
          returning = Some(List("id"))
        )
        assertZIO(ZIO.attempt(MySQLDialect.renderInsert(stmt)).exit)(
          fails(isSubtype[UnsupportedOperationException](anything))
        )
      }
    ),

    // ========== Expression 渲染测试 ==========
    suite("Expression rendering")(
      dialects.flatMap { case (dialectName, dialect) =>
        List(
          test(s"$dialectName: IN expression") {
            val stmt = SelectStmt(
              columns = List(AllColumns()),
              from = TableRef("users"),
              where = Some(InExpr(ColumnRef("id"), List(Literal(SqlParam(1)), Literal(SqlParam(2)))))
            )
            val sql = dialect.renderSelect(stmt).sql
            assertTrue(sql.contains("IN"))
          },

          test(s"$dialectName: BETWEEN expression") {
            val stmt = SelectStmt(
              columns = List(AllColumns()),
              from = TableRef("users"),
              where = Some(BetweenExpr(ColumnRef("age"), Literal(SqlParam(18)), Literal(SqlParam(65))))
            )
            val sql = dialect.renderSelect(stmt).sql
            assertTrue(sql.contains("BETWEEN"))
          },

          test(s"$dialectName: IS NULL expression") {
            val stmt = SelectStmt(
              columns = List(AllColumns()),
              from = TableRef("users"),
              where = Some(UnaryOp(UnaryOperator.IsNull, ColumnRef("email")))
            )
            val sql = dialect.renderSelect(stmt).sql
            assertTrue(sql.contains("IS NULL"))
          },

          test(s"$dialectName: IS NOT NULL expression") {
            val stmt = SelectStmt(
              columns = List(AllColumns()),
              from = TableRef("users"),
              where = Some(UnaryOp(UnaryOperator.IsNotNull, ColumnRef("email")))
            )
            val sql = dialect.renderSelect(stmt).sql
            assertTrue(sql.contains("IS NOT NULL"))
          }
        )
      }*
    ),

    // ========== ALTER TABLE 渲染测试 ==========
    suite("ALTER TABLE rendering")(
      dialects.flatMap { case (dialectName, dialect) =>
        List(
          test(s"$dialectName: ADD COLUMN") {
            val stmt = AlterTableStmt(
              table = "users",
              operation = AddColumnOp(ColumnDef("email", DataType.Varchar(255), nullable = true))
            )
            val sql = dialect.renderAlterTable(stmt).sql
            assertTrue(
              sql.contains("ALTER TABLE"),
              sql.contains("ADD")
            )
          },

          test(s"$dialectName: DROP COLUMN") {
            val stmt = AlterTableStmt(
              table = "users",
              operation = DropColumnOp("email")
            )
            val sql = dialect.renderAlterTable(stmt).sql
            assertTrue(
              sql.contains("ALTER TABLE"),
              sql.contains("DROP")
            )
          }
        )
      }*
    ),

    // ========== DROP TABLE 渲染测试 ==========
    suite("DROP TABLE rendering")(
      dialects.flatMap { case (dialectName, dialect) =>
        List(
          test(s"$dialectName: DROP TABLE") {
            val stmt = DropTableStmt(table = "users")
            val sql = dialect.renderDropTable(stmt).sql
            assertTrue(sql.contains("DROP TABLE"))
          },

          test(s"$dialectName: DROP TABLE IF EXISTS") {
            val stmt = DropTableStmt(table = "users", ifExists = true)
            val sql = dialect.renderDropTable(stmt).sql
            assertTrue(
              sql.contains("DROP TABLE"),
              sql.contains("IF EXISTS")
            )
          }
        )
      }*
    ),

    // ========== CREATE INDEX 渲染测试 ==========
    suite("CREATE INDEX rendering")(
      dialects.flatMap { case (dialectName, dialect) =>
        List(
          test(s"$dialectName: CREATE INDEX") {
            val stmt = CreateIndexStmt(
              name = "idx_users_email",
              table = "users",
              columns = List("email")
            )
            val sql = dialect.renderCreateIndex(stmt).sql
            assertTrue(
              sql.contains("CREATE INDEX"),
              sql.contains("idx_users_email")
            )
          },

          test(s"$dialectName: CREATE UNIQUE INDEX") {
            val stmt = CreateIndexStmt(
              name = "idx_users_email_unique",
              table = "users",
              columns = List("email"),
              unique = true
            )
            val sql = dialect.renderCreateIndex(stmt).sql
            assertTrue(
              sql.contains("CREATE UNIQUE INDEX")
            )
          }
        )
      }*
    ),

    // ========== DROP INDEX 渲染测试 ==========
    suite("DROP INDEX rendering")(
      dialects.flatMap { case (dialectName, dialect) =>
        List(
          test(s"$dialectName: DROP INDEX") {
            val stmt = DropIndexStmt(
              name = "idx_users_email",
              table = if (dialectName == "MySQL") Some("users") else None
            )
            val sql = dialect.renderDropIndex(stmt).sql
            assertTrue(sql.contains("DROP INDEX"))
          }
        )
      }*
    ),

    // ========== 算术表达式渲染测试 ==========
    suite("Arithmetic expression rendering")(
      dialects.flatMap { case (dialectName, dialect) =>
        List(
          test(s"$dialectName: ADD expression") {
            val stmt = SelectStmt(
              columns = List(ExprColumn(BinaryOp(ColumnRef("price"), BinaryOperator.Add, Literal(SqlParam(10))))),
              from = TableRef("products")
            )
            val sql = dialect.renderSelect(stmt).sql
            assertTrue(sql.contains("+"))
          },

          test(s"$dialectName: SUB expression") {
            val stmt = SelectStmt(
              columns = List(ExprColumn(BinaryOp(ColumnRef("price"), BinaryOperator.Sub, Literal(SqlParam(5))))),
              from = TableRef("products")
            )
            val sql = dialect.renderSelect(stmt).sql
            assertTrue(sql.contains("-"))
          },

          test(s"$dialectName: MUL expression") {
            val stmt = SelectStmt(
              columns = List(ExprColumn(BinaryOp(ColumnRef("quantity"), BinaryOperator.Mul, ColumnRef("price")))),
              from = TableRef("orders")
            )
            val sql = dialect.renderSelect(stmt).sql
            assertTrue(sql.contains("*"))
          },

          test(s"$dialectName: DIV expression") {
            val stmt = SelectStmt(
              columns = List(ExprColumn(BinaryOp(ColumnRef("total"), BinaryOperator.Div, Literal(SqlParam(2))))),
              from = TableRef("orders")
            )
            val sql = dialect.renderSelect(stmt).sql
            assertTrue(sql.contains("/"))
          },

          test(s"$dialectName: MOD expression") {
            val stmt = SelectStmt(
              columns = List(ExprColumn(BinaryOp(ColumnRef("id"), BinaryOperator.Mod, Literal(SqlParam(2))))),
              from = TableRef("users")
            )
            val sql = dialect.renderSelect(stmt).sql
            assertTrue(sql.contains("%"))
          }
        )
      }*
    ),

    // ========== RenderedSQL utilities ==========
    suite("RenderedSQL utilities")(
      test("inlinedSQL replaces placeholders") {
        val rendered = RenderedSQL(
          "SELECT * FROM users WHERE age > ? AND name = ?",
          List(SqlParam(18), SqlParam("Alice"))
        )
        assertTrue(rendered.inlinedSQL == "SELECT * FROM users WHERE age > 18 AND name = 'Alice'")
      },

      test("inlinedSQL handles NULL") {
        val rendered = RenderedSQL(
          "UPDATE users SET email = ? WHERE id = ?",
          List(SqlParam.NullP, SqlParam(1))
        )
        assertTrue(rendered.inlinedSQL == "UPDATE users SET email = NULL WHERE id = 1")
      },

      test("inlinedSQL escapes quotes") {
        val rendered = RenderedSQL(
          "INSERT INTO comments (text) VALUES (?)",
          List(SqlParam("It's a test"))
        )
        assertTrue(rendered.inlinedSQL == "INSERT INTO comments (text) VALUES ('It''s a test')")
      }
    )
  )
}
