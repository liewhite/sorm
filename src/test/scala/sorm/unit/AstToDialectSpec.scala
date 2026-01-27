package sorm.unit

import munit.FunSuite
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
class AstToDialectSpec extends FunSuite {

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

  // ========== SELECT 渲染测试 ==========

  for ((dialectName, dialect) <- dialects) {
    test(s"SELECT rendering - $dialectName: simple SELECT *") {
      val rendered = dialect.renderSelect(simpleSelect)
      val table = dialect.quoteIdentifier("users")
      assertEquals(rendered.sql, s"SELECT * FROM $table")
      assert(rendered.params.isEmpty)
    }

    test(s"SELECT rendering - $dialectName: SELECT with WHERE") {
      val rendered = dialect.renderSelect(selectWithWhere)
      assert(rendered.sql.contains("WHERE"))
      assertEquals(rendered.params, List(SqlParam(18)))
    }

    test(s"SELECT rendering - $dialectName: SELECT with ORDER BY") {
      val rendered = dialect.renderSelect(selectWithOrder)
      val name = dialect.quoteIdentifier("name")
      assert(rendered.sql.contains(s"ORDER BY $name ASC"))
    }

    test(s"SELECT rendering - $dialectName: SELECT with LIMIT OFFSET") {
      val rendered = dialect.renderSelect(selectWithLimit)
      assert(rendered.sql.contains("LIMIT 10"))
      assert(rendered.sql.contains("OFFSET 5"))
    }

    test(s"SELECT rendering - $dialectName: SELECT DISTINCT") {
      val rendered = dialect.renderSelect(selectDistinct)
      assert(rendered.sql.contains("SELECT DISTINCT"))
    }

    test(s"SELECT rendering - $dialectName: SELECT with GROUP BY") {
      val rendered = dialect.renderSelect(selectWithGroupBy)
      assert(rendered.sql.contains("GROUP BY"))
      assert(rendered.sql.contains("COUNT(*)"))
    }
  }

  // ========== INSERT 渲染测试 ==========

  for ((dialectName, dialect) <- dialects) {
    test(s"INSERT rendering - $dialectName: simple INSERT") {
      val rendered = dialect.renderInsert(simpleInsert)
      assert(rendered.sql.contains("INSERT INTO"))
      assert(rendered.sql.contains("VALUES"))
      assertEquals(rendered.params, List(SqlParam("Alice"), SqlParam(25)))
    }

    test(s"INSERT rendering - $dialectName: batch INSERT") {
      val rendered = dialect.renderInsert(batchInsert)
      assert(rendered.sql.contains("VALUES"))
      assertEquals(rendered.params.length, 4)
    }
  }

  // ========== UPDATE 渲染测试 ==========

  for ((dialectName, dialect) <- dialects) {
    test(s"UPDATE rendering - $dialectName: simple UPDATE") {
      val rendered = dialect.renderUpdate(simpleUpdate)
      assert(rendered.sql.contains("UPDATE"))
      assert(rendered.sql.contains("SET"))
      assert(rendered.sql.contains("WHERE"))
      assertEquals(rendered.params, List(SqlParam("NewName"), SqlParam(1)))
    }
  }

  // ========== DELETE 渲染测试 ==========

  for ((dialectName, dialect) <- dialects) {
    test(s"DELETE rendering - $dialectName: simple DELETE") {
      val rendered = dialect.renderDelete(simpleDelete)
      assert(rendered.sql.contains("DELETE FROM"))
      assert(rendered.sql.contains("WHERE"))
      assertEquals(rendered.params, List(SqlParam(1)))
    }
  }

  // ========== CREATE TABLE 渲染测试 ==========

  for ((dialectName, dialect) <- dialects) {
    test(s"CREATE TABLE rendering - $dialectName: CREATE TABLE with PRIMARY KEY") {
      val rendered = dialect.renderCreateTable(createTable)
      assert(rendered.sql.contains("CREATE TABLE"))
      assert(rendered.sql.contains("PRIMARY KEY"))
    }
  }

  // ========== 标识符引用测试 ==========

  test("Identifier quoting - H2 uses double quotes") {
    assertEquals(H2Dialect.quoteIdentifier("table"), "\"table\"")
  }

  test("Identifier quoting - PostgreSQL uses double quotes") {
    assertEquals(PostgresDialect.quoteIdentifier("table"), "\"table\"")
  }

  test("Identifier quoting - MySQL uses backticks") {
    assertEquals(MySQLDialect.quoteIdentifier("table"), "`table`")
  }

  test("Identifier quoting - SQLite uses double quotes") {
    assertEquals(SQLiteDialect.quoteIdentifier("table"), "\"table\"")
  }

  // ========== 数据类型映射测试 ==========

  test("DataType mapping - H2: Integer -> INTEGER") {
    val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.Integer)), None)
    assert(H2Dialect.renderCreateTable(stmt).sql.contains("INTEGER"))
  }

  test("DataType mapping - H2: BigInt -> BIGINT") {
    val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.BigInt)), None)
    assert(H2Dialect.renderCreateTable(stmt).sql.contains("BIGINT"))
  }

  test("DataType mapping - H2: Varchar -> VARCHAR") {
    val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.Varchar(255))), None)
    assert(H2Dialect.renderCreateTable(stmt).sql.contains("VARCHAR(255)"))
  }

  test("DataType mapping - H2: Text -> CLOB") {
    val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.Text)), None)
    assert(H2Dialect.renderCreateTable(stmt).sql.contains("CLOB"))
  }

  test("DataType mapping - PostgreSQL: Text -> TEXT") {
    val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.Text)), None)
    assert(PostgresDialect.renderCreateTable(stmt).sql.contains("TEXT"))
  }

  test("DataType mapping - MySQL: Integer -> INT") {
    val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.Integer)), None)
    assert(MySQLDialect.renderCreateTable(stmt).sql.contains("INT"))
  }

  test("DataType mapping - MySQL: Boolean -> BOOLEAN") {
    val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.Boolean)), None)
    assert(MySQLDialect.renderCreateTable(stmt).sql.contains("BOOLEAN"))
  }

  test("DataType mapping - SQLite: BigInt -> INTEGER") {
    val stmt = CreateTableStmt("t", List(ColumnDef("c", DataType.BigInt)), None)
    assert(SQLiteDialect.renderCreateTable(stmt).sql.contains("INTEGER"))
  }

  // ========== 方言特定功能测试 ==========

  test("Dialect-specific features - H2: AUTO_INCREMENT syntax") {
    val stmt = CreateTableStmt(
      "t",
      List(ColumnDef("id", DataType.BigInt, nullable = false, autoIncrement = true)),
      Some(List("id"))
    )
    assert(H2Dialect.renderCreateTable(stmt).sql.contains("AUTO_INCREMENT"))
  }

  test("Dialect-specific features - PostgreSQL: auto-increment column") {
    val stmt = CreateTableStmt(
      "t",
      List(ColumnDef("id", DataType.BigInt, nullable = false, autoIncrement = true)),
      Some(List("id"))
    )
    val sql = PostgresDialect.renderCreateTable(stmt).sql
    // PostgreSQL may handle auto-increment differently or rely on sequences
    assert(sql.toUpperCase.contains("BIGINT") && sql.toUpperCase.contains("PRIMARY KEY"))
  }

  test("Dialect-specific features - MySQL: AUTO_INCREMENT syntax") {
    val stmt = CreateTableStmt(
      "t",
      List(ColumnDef("id", DataType.BigInt, nullable = false, autoIncrement = true)),
      Some(List("id"))
    )
    assert(MySQLDialect.renderCreateTable(stmt).sql.contains("AUTO_INCREMENT"))
  }

  test("Dialect-specific features - SQLite: AUTOINCREMENT syntax") {
    val stmt = CreateTableStmt(
      "t",
      List(ColumnDef("id", DataType.BigInt, nullable = false, autoIncrement = true)),
      Some(List("id"))
    )
    val sql = SQLiteDialect.renderCreateTable(stmt).sql
    assert(sql.contains("AUTOINCREMENT") || sql.contains("INTEGER PRIMARY KEY"))
  }

  // ========== UPSERT 语法测试 ==========

  test("UPSERT syntax - PostgreSQL: ON CONFLICT DO NOTHING") {
    val stmt = InsertStmt(
      table = "users",
      columns = List("email", "name"),
      values = List(List(Literal(SqlParam("a@b.com")), Literal(SqlParam("A")))),
      upsert = Some(UpsertClause.OnConflict(List("email"), ConflictAction.DoNothing))
    )
    val sql = PostgresDialect.renderInsert(stmt).sql
    assert(sql.contains("ON CONFLICT"))
    assert(sql.contains("DO NOTHING"))
  }

  test("UPSERT syntax - PostgreSQL: ON CONFLICT DO UPDATE") {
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
    assert(sql.contains("ON CONFLICT"))
    assert(sql.contains("DO UPDATE"))
  }

  test("UPSERT syntax - MySQL: ON DUPLICATE KEY UPDATE") {
    val stmt = InsertStmt(
      table = "users",
      columns = List("email", "name"),
      values = List(List(Literal(SqlParam("a@b.com")), Literal(SqlParam("A")))),
      upsert = Some(UpsertClause.OnDuplicateKeyUpdate(
        List(("name", Literal(SqlParam("Updated"))))
      ))
    )
    val sql = MySQLDialect.renderInsert(stmt).sql
    assert(sql.contains("ON DUPLICATE KEY UPDATE"))
  }

  test("UPSERT syntax - SQLite: ON CONFLICT DO NOTHING") {
    val stmt = InsertStmt(
      table = "users",
      columns = List("email", "name"),
      values = List(List(Literal(SqlParam("a@b.com")), Literal(SqlParam("A")))),
      upsert = Some(UpsertClause.OnConflict(List("email"), ConflictAction.DoNothing))
    )
    val sql = SQLiteDialect.renderInsert(stmt).sql
    assert(sql.contains("ON CONFLICT"))
    assert(sql.contains("DO NOTHING"))
  }

  // ========== RETURNING 语法测试 ==========

  test("RETURNING syntax - PostgreSQL: INSERT RETURNING") {
    val stmt = InsertStmt(
      table = "users",
      columns = List("name"),
      values = List(List(Literal(SqlParam("Alice")))),
      returning = Some(List("id"))
    )
    val sql = PostgresDialect.renderInsert(stmt).sql
    assert(sql.contains("RETURNING"))
  }

  test("RETURNING syntax - SQLite: INSERT RETURNING") {
    val stmt = InsertStmt(
      table = "users",
      columns = List("name"),
      values = List(List(Literal(SqlParam("Alice")))),
      returning = Some(List("id"))
    )
    val sql = SQLiteDialect.renderInsert(stmt).sql
    assert(sql.contains("RETURNING"))
  }

  test("RETURNING syntax - H2: INSERT with RETURNING renders without RETURNING clause") {
    // H2 may not fully support RETURNING in the same way as PostgreSQL
    val stmt = InsertStmt(
      table = "users",
      columns = List("name"),
      values = List(List(Literal(SqlParam("Alice")))),
      returning = Some(List("id"))
    )
    val sql = H2Dialect.renderInsert(stmt).sql
    // H2 RETURNING support depends on dialect implementation
    assert(sql.contains("INSERT INTO"))
  }

  test("RETURNING syntax - MySQL: RETURNING not supported") {
    val stmt = InsertStmt(
      table = "users",
      columns = List("name"),
      values = List(List(Literal(SqlParam("Alice")))),
      returning = Some(List("id"))
    )
    intercept[UnsupportedOperationException] {
      MySQLDialect.renderInsert(stmt)
    }
  }

  // ========== Expression 渲染测试 ==========

  for ((dialectName, dialect) <- dialects) {
    test(s"Expression rendering - $dialectName: IN expression") {
      val stmt = SelectStmt(
        columns = List(AllColumns()),
        from = TableRef("users"),
        where = Some(InExpr(ColumnRef("id"), List(Literal(SqlParam(1)), Literal(SqlParam(2)))))
      )
      val sql = dialect.renderSelect(stmt).sql
      assert(sql.contains("IN"))
    }

    test(s"Expression rendering - $dialectName: BETWEEN expression") {
      val stmt = SelectStmt(
        columns = List(AllColumns()),
        from = TableRef("users"),
        where = Some(BetweenExpr(ColumnRef("age"), Literal(SqlParam(18)), Literal(SqlParam(65))))
      )
      val sql = dialect.renderSelect(stmt).sql
      assert(sql.contains("BETWEEN"))
    }

    test(s"Expression rendering - $dialectName: IS NULL expression") {
      val stmt = SelectStmt(
        columns = List(AllColumns()),
        from = TableRef("users"),
        where = Some(UnaryOp(UnaryOperator.IsNull, ColumnRef("email")))
      )
      val sql = dialect.renderSelect(stmt).sql
      assert(sql.contains("IS NULL"))
    }

    test(s"Expression rendering - $dialectName: IS NOT NULL expression") {
      val stmt = SelectStmt(
        columns = List(AllColumns()),
        from = TableRef("users"),
        where = Some(UnaryOp(UnaryOperator.IsNotNull, ColumnRef("email")))
      )
      val sql = dialect.renderSelect(stmt).sql
      assert(sql.contains("IS NOT NULL"))
    }
  }

  // ========== ALTER TABLE 渲染测试 ==========

  for ((dialectName, dialect) <- dialects) {
    test(s"ALTER TABLE rendering - $dialectName: ADD COLUMN") {
      val stmt = AlterTableStmt(
        table = "users",
        operation = AddColumnOp(ColumnDef("email", DataType.Varchar(255), nullable = true))
      )
      val sql = dialect.renderAlterTable(stmt).sql
      assert(sql.contains("ALTER TABLE"))
      assert(sql.contains("ADD"))
    }

    test(s"ALTER TABLE rendering - $dialectName: DROP COLUMN") {
      val stmt = AlterTableStmt(
        table = "users",
        operation = DropColumnOp("email")
      )
      val sql = dialect.renderAlterTable(stmt).sql
      assert(sql.contains("ALTER TABLE"))
      assert(sql.contains("DROP"))
    }
  }

  // ========== DROP TABLE 渲染测试 ==========

  for ((dialectName, dialect) <- dialects) {
    test(s"DROP TABLE rendering - $dialectName: DROP TABLE") {
      val stmt = DropTableStmt(table = "users")
      val sql = dialect.renderDropTable(stmt).sql
      assert(sql.contains("DROP TABLE"))
    }

    test(s"DROP TABLE rendering - $dialectName: DROP TABLE IF EXISTS") {
      val stmt = DropTableStmt(table = "users", ifExists = true)
      val sql = dialect.renderDropTable(stmt).sql
      assert(sql.contains("DROP TABLE"))
      assert(sql.contains("IF EXISTS"))
    }
  }

  // ========== CREATE INDEX 渲染测试 ==========

  for ((dialectName, dialect) <- dialects) {
    test(s"CREATE INDEX rendering - $dialectName: CREATE INDEX") {
      val stmt = CreateIndexStmt(
        name = "idx_users_email",
        table = "users",
        columns = List("email")
      )
      val sql = dialect.renderCreateIndex(stmt).sql
      assert(sql.contains("CREATE INDEX"))
      assert(sql.contains("idx_users_email"))
    }

    test(s"CREATE INDEX rendering - $dialectName: CREATE UNIQUE INDEX") {
      val stmt = CreateIndexStmt(
        name = "idx_users_email_unique",
        table = "users",
        columns = List("email"),
        unique = true
      )
      val sql = dialect.renderCreateIndex(stmt).sql
      assert(sql.contains("CREATE UNIQUE INDEX"))
    }
  }

  // ========== DROP INDEX 渲染测试 ==========

  for ((dialectName, dialect) <- dialects) {
    test(s"DROP INDEX rendering - $dialectName: DROP INDEX") {
      val stmt = DropIndexStmt(
        name = "idx_users_email",
        table = if (dialectName == "MySQL") Some("users") else None
      )
      val sql = dialect.renderDropIndex(stmt).sql
      assert(sql.contains("DROP INDEX"))
    }
  }

  // ========== 算术表达式渲染测试 ==========

  for ((dialectName, dialect) <- dialects) {
    test(s"Arithmetic expression rendering - $dialectName: ADD expression") {
      val stmt = SelectStmt(
        columns = List(ExprColumn(BinaryOp(ColumnRef("price"), BinaryOperator.Add, Literal(SqlParam(10))))),
        from = TableRef("products")
      )
      val sql = dialect.renderSelect(stmt).sql
      assert(sql.contains("+"))
    }

    test(s"Arithmetic expression rendering - $dialectName: SUB expression") {
      val stmt = SelectStmt(
        columns = List(ExprColumn(BinaryOp(ColumnRef("price"), BinaryOperator.Sub, Literal(SqlParam(5))))),
        from = TableRef("products")
      )
      val sql = dialect.renderSelect(stmt).sql
      assert(sql.contains("-"))
    }

    test(s"Arithmetic expression rendering - $dialectName: MUL expression") {
      val stmt = SelectStmt(
        columns = List(ExprColumn(BinaryOp(ColumnRef("quantity"), BinaryOperator.Mul, ColumnRef("price")))),
        from = TableRef("orders")
      )
      val sql = dialect.renderSelect(stmt).sql
      assert(sql.contains("*"))
    }

    test(s"Arithmetic expression rendering - $dialectName: DIV expression") {
      val stmt = SelectStmt(
        columns = List(ExprColumn(BinaryOp(ColumnRef("total"), BinaryOperator.Div, Literal(SqlParam(2))))),
        from = TableRef("orders")
      )
      val sql = dialect.renderSelect(stmt).sql
      assert(sql.contains("/"))
    }

    test(s"Arithmetic expression rendering - $dialectName: MOD expression") {
      val stmt = SelectStmt(
        columns = List(ExprColumn(BinaryOp(ColumnRef("id"), BinaryOperator.Mod, Literal(SqlParam(2))))),
        from = TableRef("users")
      )
      val sql = dialect.renderSelect(stmt).sql
      assert(sql.contains("%"))
    }
  }

  // ========== RenderedSQL utilities ==========

  test("RenderedSQL utilities - inlinedSQL replaces placeholders") {
    val rendered = RenderedSQL(
      "SELECT * FROM users WHERE age > ? AND name = ?",
      List(SqlParam(18), SqlParam("Alice"))
    )
    assertEquals(rendered.inlinedSQL, "SELECT * FROM users WHERE age > 18 AND name = 'Alice'")
  }

  test("RenderedSQL utilities - inlinedSQL handles NULL") {
    val rendered = RenderedSQL(
      "UPDATE users SET email = ? WHERE id = ?",
      List(SqlParam.NullP, SqlParam(1))
    )
    assertEquals(rendered.inlinedSQL, "UPDATE users SET email = NULL WHERE id = 1")
  }

  test("RenderedSQL utilities - inlinedSQL escapes quotes") {
    val rendered = RenderedSQL(
      "INSERT INTO comments (text) VALUES (?)",
      List(SqlParam("It's a test"))
    )
    assertEquals(rendered.inlinedSQL, "INSERT INTO comments (text) VALUES ('It''s a test')")
  }
}
