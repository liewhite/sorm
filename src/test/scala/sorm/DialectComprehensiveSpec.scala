package sorm

import zio.*
import zio.test.*
import zio.test.Assertion.*
import sorm.ast.*
import sorm.dialect.*

/** 全面测试所有方言的 SQL 渲染功能
  *
  * 测试覆盖:
  * - 所有 4 种方言: H2, PostgreSQL, MySQL, SQLite
  * - 所有 SQL 语句类型: SELECT, INSERT, UPDATE, DELETE, CREATE TABLE
  * - 所有表达式类型: 运算符, 聚合函数, IN, BETWEEN, CASE WHEN, 子查询
  * - 方言特定功能: RETURNING, UPSERT, ILIKE
  * - 特性检测和错误处理
  */
object DialectComprehensiveSpec extends ZIOSpecDefault {

  // 测试所有方言
  val allDialects = List(
    ("H2", H2Dialect),
    ("PostgreSQL", PostgresDialect),
    ("MySQL", MySQLDialect),
    ("SQLite", SQLiteDialect)
  )

  override def spec = suite("DialectComprehensiveSpec")(
    // 1. 基础 SELECT 测试 (所有方言通用)
    suite("SELECT - Common Features")(
      allDialects.map { case (dialectName, dialect) =>
        suite(s"$dialectName")(
          testSelectBasics(dialect),
          testSelectWithExpressions(dialect),
          testSelectWithJoins(dialect),
          testSelectWithSubquery(dialect)
        )
      }*
    ),

    // 2. INSERT 测试 (包括方言特定的 UPSERT)
    suite("INSERT")(
      allDialects.map { case (dialectName, dialect) =>
        suite(s"$dialectName")(
          testInsertBasics(dialect)
        )
      }*
    ),

    // 3. UPDATE 测试
    suite("UPDATE")(
      allDialects.map { case (dialectName, dialect) =>
        suite(s"$dialectName")(
          testUpdateBasics(dialect)
        )
      }*
    ),

    // 4. DELETE 测试
    suite("DELETE")(
      allDialects.map { case (dialectName, dialect) =>
        suite(s"$dialectName")(
          testDeleteBasics(dialect)
        )
      }*
    ),

    // 5. CREATE TABLE 测试 (数据类型映射)
    suite("CREATE TABLE")(
      suite("H2")(testCreateTableDataTypes(H2Dialect, H2DataTypes)),
      suite("PostgreSQL")(testCreateTableDataTypes(PostgresDialect, PostgresDataTypes)),
      suite("MySQL")(testCreateTableDataTypes(MySQLDialect, MySQLDataTypes)),
      suite("SQLite")(testCreateTableDataTypes(SQLiteDialect, SQLiteDataTypes))
    ),

    // 6. 方言特定功能
    suite("Dialect-Specific Features")(
      suite("RETURNING")(
        test("PostgreSQL supports RETURNING") {
          testReturning(PostgresDialect, """RETURNING "id"""")
        },
        test("SQLite supports RETURNING") {
          testReturning(SQLiteDialect, """RETURNING "id"""")
        },
        test("H2 supports RETURNING via feature flag") {
          val stmt = InsertStmt(
            table = "users",
            columns = List("name"),
            values = List(List(Literal("Alice"))),
            returning = Some(List("id"))
          )
          assertTrue(
            H2Dialect.canExecute(stmt).isRight,
            stmt.requiredFeatures.contains(Feature.Returning)
          )
        },
        test("MySQL does not support RETURNING") {
          val stmt = InsertStmt(
            table = "users",
            columns = List("name"),
            values = List(List(Literal("Alice"))),
            returning = Some(List("id"))
          )
          val result = try {
            MySQLDialect.renderInsert(stmt)
            false
          } catch {
            case _: UnsupportedOperationException => true
            case _: Throwable => false
          }
          assertTrue(result)
        }
      ),

      suite("UPSERT - ON CONFLICT")(
        test("PostgreSQL ON CONFLICT DO NOTHING") {
          testOnConflictDoNothing(PostgresDialect)
        },
        test("PostgreSQL ON CONFLICT DO UPDATE") {
          testOnConflictDoUpdate(PostgresDialect)
        },
        test("SQLite ON CONFLICT DO NOTHING") {
          testOnConflictDoNothing(SQLiteDialect)
        },
        test("SQLite ON CONFLICT DO UPDATE") {
          testOnConflictDoUpdate(SQLiteDialect)
        }
      ),

      suite("UPSERT - ON DUPLICATE KEY UPDATE")(
        test("MySQL ON DUPLICATE KEY UPDATE") {
          testOnDuplicateKeyUpdate(MySQLDialect)
        }
      ),

      suite("ILIKE Support")(
        test("H2 supports ILIKE") {
          val stmt = SelectStmt(
            columns = List(AllColumns()),
            from = TableRef("users"),
            where = Some(BinaryOp(ColumnRef("name"), BinaryOperator.ILike, Literal("alice")))
          )
          val rendered = H2Dialect.renderSelect(stmt)
          assertTrue(rendered.sql.contains("ILIKE"))
        },
        test("PostgreSQL supports ILIKE (default implementation)") {
          val stmt = SelectStmt(
            columns = List(AllColumns()),
            from = TableRef("users"),
            where = Some(BinaryOp(ColumnRef("name"), BinaryOperator.ILike, Literal("alice")))
          )
          val rendered = PostgresDialect.renderSelect(stmt)
          assertTrue(rendered.sql.contains("ILIKE"))
        },
        test("MySQL does not support ILIKE") {
          val stmt = SelectStmt(
            columns = List(AllColumns()),
            from = TableRef("users"),
            where = Some(BinaryOp(ColumnRef("name"), BinaryOperator.ILike, Literal("alice")))
          )
          val result = try {
            MySQLDialect.renderSelect(stmt)
            false
          } catch {
            case _: UnsupportedOperationException => true
            case _: Throwable => false
          }
          assertTrue(result)
        },
        test("SQLite does not support ILIKE") {
          val stmt = SelectStmt(
            columns = List(AllColumns()),
            from = TableRef("users"),
            where = Some(BinaryOp(ColumnRef("name"), BinaryOperator.ILike, Literal("alice")))
          )
          val result = try {
            SQLiteDialect.renderSelect(stmt)
            false
          } catch {
            case _: UnsupportedOperationException => true
            case _: Throwable => false
          }
          assertTrue(result)
        }
      ),

      suite("NULLS FIRST/LAST")(
        test("H2 supports NULLS FIRST/LAST") {
          testNullsHandling(H2Dialect, supported = true)
        },
        test("PostgreSQL supports NULLS FIRST/LAST") {
          testNullsHandling(PostgresDialect, supported = true)
        },
        test("MySQL supports NULLS FIRST/LAST") {
          testNullsHandling(MySQLDialect, supported = true)
        },
        test("SQLite does not support NULLS FIRST/LAST") {
          val stmt = SelectStmt(
            columns = List(AllColumns()),
            from = TableRef("users"),
            orderBy = List(OrderByClause(ColumnRef("email"), nullsHandling = NullsHandling.NullsFirst))
          )
          val result = try {
            SQLiteDialect.renderSelect(stmt)
            false
          } catch {
            case _: UnsupportedOperationException => true
            case _: Throwable => false
          }
          assertTrue(result)
        }
      )
    ),

    // 7. 特性检测
    suite("Feature Detection")(
      test("canExecute detects unsupported features") {
        val stmt = InsertStmt(
          table = "users",
          columns = List("name"),
          values = List(List(Literal("Alice"))),
          returning = Some(List("id"))
        )
        assertTrue(
          MySQLDialect.canExecute(stmt).isLeft
        )
      },

      test("canExecute allows supported features") {
        val stmt = InsertStmt(
          table = "users",
          columns = List("name"),
          values = List(List(Literal("Alice"))),
          returning = Some(List("id"))
        )
        assertTrue(
          PostgresDialect.canExecute(stmt).isRight
        )
      }
    ),

    // 8. 标识符引用
    suite("Identifier Quoting")(
      test("H2 uses double quotes") {
        assertTrue(H2Dialect.quoteIdentifier("name") == """"name"""")
      },
      test("PostgreSQL uses double quotes") {
        assertTrue(PostgresDialect.quoteIdentifier("name") == """"name"""")
      },
      test("MySQL uses backticks") {
        assertTrue(MySQLDialect.quoteIdentifier("name") == "`name`")
      },
      test("SQLite uses double quotes") {
        assertTrue(SQLiteDialect.quoteIdentifier("name") == """"name"""")
      }
    ),

    // 9. DDL 操作测试 (ALTER TABLE, DROP TABLE, CREATE INDEX, DROP INDEX)
    suite("DDL Operations")(
      suite("ALTER TABLE")(
        allDialects.map { case (dialectName, dialect) =>
          suite(s"$dialectName")(
            testAlterTableAddColumn(dialect),
            testAlterTableDropColumn(dialect),
            testAlterTableAlterColumn(dialect),
            testAlterTablePrimaryKey(dialect)
          )
        }*
      ),
      suite("DROP TABLE")(
        allDialects.map { case (dialectName, dialect) =>
          suite(s"$dialectName")(
            testDropTable(dialect)
          )
        }*
      ),
      suite("TRUNCATE TABLE")(
        allDialects.map { case (dialectName, dialect) =>
          suite(s"$dialectName")(
            testTruncateTable(dialect)
          )
        }*
      ),
      suite("CREATE INDEX")(
        allDialects.map { case (dialectName, dialect) =>
          suite(s"$dialectName")(
            testCreateIndex(dialect)
          )
        }*
      ),
      suite("DROP INDEX")(
        allDialects.map { case (dialectName, dialect) =>
          suite(s"$dialectName")(
            testDropIndex(dialect)
          )
        }*
      )
    )
  )

  // ========== 测试辅助方法 ==========

  /** 测试基础 SELECT 功能 */
  def testSelectBasics(dialect: Dialect): Spec[Any, Nothing] = suite("Basic SELECT")(
    test("select all columns") {
      val stmt = SelectStmt(columns = List(AllColumns()), from = TableRef("users"))
      val rendered = dialect.renderSelect(stmt)
      val tableName = dialect.quoteIdentifier("users")
      assertTrue(
        rendered.sql == s"SELECT * FROM $tableName",
        rendered.params.isEmpty
      )
    },

    test("select specific columns") {
      val stmt = SelectStmt(
        columns = List(
          ExprColumn(ColumnRef("id")),
          ExprColumn(ColumnRef("name"))
        ),
        from = TableRef("users")
      )
      val rendered = dialect.renderSelect(stmt)
      val id = dialect.quoteIdentifier("id")
      val name = dialect.quoteIdentifier("name")
      val table = dialect.quoteIdentifier("users")
      assertTrue(
        rendered.sql == s"SELECT $id, $name FROM $table"
      )
    },

    test("select distinct") {
      val stmt = SelectStmt(
        columns = List(ExprColumn(ColumnRef("name"))),
        from = TableRef("users"),
        distinct = true
      )
      val rendered = dialect.renderSelect(stmt)
      assertTrue(rendered.sql.contains("SELECT DISTINCT"))
    },

    test("select with where") {
      val stmt = SelectStmt(
        columns = List(AllColumns()),
        from = TableRef("users"),
        where = Some(BinaryOp(ColumnRef("age"), BinaryOperator.Gt, Literal(18)))
      )
      val rendered = dialect.renderSelect(stmt)
      assertTrue(
        rendered.sql.contains("WHERE"),
        rendered.params == List(18)
      )
    },

    test("select with order by") {
      val stmt = SelectStmt(
        columns = List(AllColumns()),
        from = TableRef("users"),
        orderBy = List(OrderByClause(ColumnRef("age"), SortDirection.Desc))
      )
      val rendered = dialect.renderSelect(stmt)
      val age = dialect.quoteIdentifier("age")
      assertTrue(
        rendered.sql.contains(s"ORDER BY $age DESC")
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
        rendered.sql.contains("LIMIT 10"),
        rendered.sql.contains("OFFSET 20")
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
      val dept = dialect.quoteIdentifier("department")
      assertTrue(
        rendered.sql.contains(s"GROUP BY $dept")
      )
    },

    test("select with having") {
      val stmt = SelectStmt(
        columns = List(
          ExprColumn(ColumnRef("department")),
          ExprColumn(Count())
        ),
        from = TableRef("employees"),
        groupBy = List(ColumnRef("department")),
        having = Some(BinaryOp(Count(), BinaryOperator.Gt, Literal(5)))
      )
      val rendered = dialect.renderSelect(stmt)
      assertTrue(
        rendered.sql.contains("HAVING"),
        rendered.params.contains(5)
      )
    }
  )

  /** 测试各种表达式 */
  def testSelectWithExpressions(dialect: Dialect): Spec[Any, Nothing] = suite("Expressions")(
    test("aggregate functions") {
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
        rendered.sql.contains("COUNT(*)"),
        rendered.sql.contains("SUM"),
        rendered.sql.contains("AVG"),
        rendered.sql.contains("MIN"),
        rendered.sql.contains("MAX")
      )
    },

    test("IN expression") {
      val stmt = SelectStmt(
        columns = List(AllColumns()),
        from = TableRef("users"),
        where = Some(InExpr(ColumnRef("id"), List(Literal(1), Literal(2), Literal(3))))
      )
      val rendered = dialect.renderSelect(stmt)
      assertTrue(
        rendered.sql.contains("IN"),
        rendered.params == List(1, 2, 3)
      )
    },

    test("BETWEEN expression") {
      val stmt = SelectStmt(
        columns = List(AllColumns()),
        from = TableRef("users"),
        where = Some(BetweenExpr(ColumnRef("age"), Literal(18), Literal(65)))
      )
      val rendered = dialect.renderSelect(stmt)
      assertTrue(
        rendered.sql.contains("BETWEEN"),
        rendered.params == List(18, 65)
      )
    },

    test("CASE WHEN expression") {
      val stmt = SelectStmt(
        columns = List(
          ExprColumn(
            CaseExpr(
              whenClauses = List(
                (BinaryOp(ColumnRef("age"), BinaryOperator.Lt, Literal(18)), Literal("minor")),
                (BinaryOp(ColumnRef("age"), BinaryOperator.Ge, Literal(65)), Literal("senior"))
              ),
              elseClause = Some(Literal("adult"))
            ),
            Some("category")
          )
        ),
        from = TableRef("users")
      )
      val rendered = dialect.renderSelect(stmt)
      assertTrue(
        rendered.sql.contains("CASE"),
        rendered.sql.contains("WHEN"),
        rendered.sql.contains("THEN"),
        rendered.sql.contains("ELSE"),
        rendered.sql.contains("END")
      )
    },

    suite("unary operators")(
      test("NOT") {
        val expr = UnaryOp(UnaryOperator.Not, BinaryOp(ColumnRef("active"), BinaryOperator.Eq, Literal(true)))
        val stmt = SelectStmt(
          columns = List(AllColumns()),
          from = TableRef("users"),
          where = Some(expr)
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(rendered.sql.contains("NOT"))
      },
      test("IS NULL") {
        val expr = UnaryOp(UnaryOperator.IsNull, ColumnRef("email"))
        val stmt = SelectStmt(
          columns = List(AllColumns()),
          from = TableRef("users"),
          where = Some(expr)
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(rendered.sql.contains("IS NULL"))
      },
      test("IS NOT NULL") {
        val expr = UnaryOp(UnaryOperator.IsNotNull, ColumnRef("email"))
        val stmt = SelectStmt(
          columns = List(AllColumns()),
          from = TableRef("users"),
          where = Some(expr)
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(rendered.sql.contains("IS NOT NULL"))
      },
      test("Negative") {
        val expr = UnaryOp(UnaryOperator.Negative, ColumnRef("balance"))
        val stmt = SelectStmt(
          columns = List(AllColumns()),
          from = TableRef("users"),
          where = Some(expr)
        )
        val rendered = dialect.renderSelect(stmt)
        assertTrue(rendered.sql.contains("-"))
      }
    ),

    test("arithmetic operators") {
      val stmt = SelectStmt(
        columns = List(
          ExprColumn(BinaryOp(ColumnRef("price"), BinaryOperator.Add, Literal(10))),
          ExprColumn(BinaryOp(ColumnRef("price"), BinaryOperator.Sub, Literal(5))),
          ExprColumn(BinaryOp(ColumnRef("price"), BinaryOperator.Mul, Literal(2))),
          ExprColumn(BinaryOp(ColumnRef("price"), BinaryOperator.Div, Literal(2))),
          ExprColumn(BinaryOp(ColumnRef("price"), BinaryOperator.Mod, Literal(3)))
        ),
        from = TableRef("products")
      )
      val rendered = dialect.renderSelect(stmt)
      assertTrue(
        rendered.sql.contains("+"),
        rendered.sql.contains("-"),
        rendered.sql.contains("*"),
        rendered.sql.contains("/"),
        rendered.sql.contains("%")
      )
    },

    test("string concatenation") {
      val stmt = SelectStmt(
        columns = List(
          ExprColumn(
            BinaryOp(
              BinaryOp(ColumnRef("first_name"), BinaryOperator.Concat, Literal(" ")),
              BinaryOperator.Concat,
              ColumnRef("last_name")
            ),
            Some("full_name")
          )
        ),
        from = TableRef("users")
      )
      val rendered = dialect.renderSelect(stmt)
      assertTrue(rendered.sql.contains("||"))
    },

    test("function call") {
      val stmt = SelectStmt(
        columns = List(
          ExprColumn(FunctionCall("UPPER", List(ColumnRef("name"))))
        ),
        from = TableRef("users")
      )
      val rendered = dialect.renderSelect(stmt)
      assertTrue(rendered.sql.contains("UPPER"))
    }
  )

  /** 测试 JOIN */
  def testSelectWithJoins(dialect: Dialect): Spec[Any, Nothing] = suite("JOINs")(
    test("INNER JOIN") {
      testJoin(dialect, JoinType.Inner, "INNER JOIN")
    },
    test("LEFT JOIN") {
      testJoin(dialect, JoinType.Left, "LEFT JOIN")
    },
    test("RIGHT JOIN") {
      testJoin(dialect, JoinType.Right, "RIGHT JOIN")
    },
    test("FULL JOIN") {
      testJoin(dialect, JoinType.Full, "FULL JOIN")
    },
    test("CROSS JOIN") {
      testJoin(dialect, JoinType.Cross, "CROSS JOIN")
    },
    test("table with alias") {
      val stmt = SelectStmt(
        columns = List(AllColumns()),
        from = TableRef("users", Some("u"))
      )
      val rendered = dialect.renderSelect(stmt)
      val users = dialect.quoteIdentifier("users")
      val u = dialect.quoteIdentifier("u")
      assertTrue(rendered.sql == s"SELECT * FROM $users $u")
    }
  )

  def testJoin(dialect: Dialect, joinType: JoinType, expectedJoinStr: String): TestResult = {
    val stmt = SelectStmt(
      columns = List(AllColumns()),
      from = JoinClause(
        left = TableRef("users"),
        right = TableRef("orders"),
        joinType = joinType,
        on = BinaryOp(
          ColumnRef("id", Some("users")),
          BinaryOperator.Eq,
          ColumnRef("user_id", Some("orders"))
        )
      )
    )
    val rendered = dialect.renderSelect(stmt)
    assertTrue(
      rendered.sql.contains(expectedJoinStr),
      rendered.sql.contains("ON")
    )
  }

  /** 测试子查询 */
  def testSelectWithSubquery(dialect: Dialect): Spec[Any, Nothing] = suite("Subqueries")(
    test("subquery in SELECT") {
      val subquery = SelectStmt(
        columns = List(ExprColumn(Count())),
        from = TableRef("orders"),
        where = Some(BinaryOp(
          ColumnRef("user_id", Some("orders")),
          BinaryOperator.Eq,
          ColumnRef("id", Some("users"))
        ))
      )
      val stmt = SelectStmt(
        columns = List(
          ExprColumn(ColumnRef("name")),
          ExprColumn(SubqueryExpr(subquery), Some("order_count"))
        ),
        from = TableRef("users")
      )
      val rendered = dialect.renderSelect(stmt)
      assertTrue(
        rendered.sql.count(_ == '(') >= 1,
        rendered.sql.contains("SELECT")
      )
    },

    test("subquery in FROM") {
      val subquery = SelectStmt(
        columns = List(ExprColumn(ColumnRef("user_id")), ExprColumn(Count())),
        from = TableRef("orders"),
        groupBy = List(ColumnRef("user_id"))
      )
      val stmt = SelectStmt(
        columns = List(AllColumns()),
        from = SubqueryFrom(subquery, "order_counts")
      )
      val rendered = dialect.renderSelect(stmt)
      val alias = dialect.quoteIdentifier("order_counts")
      assertTrue(
        rendered.sql.contains(s") $alias")
      )
    }
  )

  /** 测试 INSERT */
  def testInsertBasics(dialect: Dialect): Spec[Any, Nothing] = suite("Basic INSERT")(
    test("single row insert") {
      val stmt = InsertStmt(
        table = "users",
        columns = List("name", "age"),
        values = List(List(Literal("Alice"), Literal(25)))
      )
      val rendered = dialect.renderInsert(stmt)
      assertTrue(
        rendered.sql.contains("INSERT INTO"),
        rendered.sql.contains("VALUES"),
        rendered.params == List("Alice", 25)
      )
    },

    test("batch insert") {
      val stmt = InsertStmt(
        table = "users",
        columns = List("name", "age"),
        values = List(
          List(Literal("Alice"), Literal(25)),
          List(Literal("Bob"), Literal(30))
        )
      )
      val rendered = dialect.renderInsert(stmt)
      assertTrue(
        rendered.sql.contains("VALUES"),
        rendered.sql.count(_ == '(') >= 2,  // At least 2 value tuples
        rendered.params == List("Alice", 25, "Bob", 30)
      )
    }
  )

  /** 测试 UPDATE */
  def testUpdateBasics(dialect: Dialect): Spec[Any, Nothing] = suite("Basic UPDATE")(
    test("update single column") {
      val stmt = UpdateStmt(
        table = "users",
        assignments = List(("age", Literal(26))),
        where = Some(BinaryOp(ColumnRef("id"), BinaryOperator.Eq, Literal(1)))
      )
      val rendered = dialect.renderUpdate(stmt)
      assertTrue(
        rendered.sql.contains("UPDATE"),
        rendered.sql.contains("SET"),
        rendered.sql.contains("WHERE"),
        rendered.params == List(26, 1)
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
        rendered.params == List("Alice2", 26, 1)
      )
    }
  )

  /** 测试 DELETE */
  def testDeleteBasics(dialect: Dialect): Spec[Any, Nothing] = suite("Basic DELETE")(
    test("delete with where") {
      val stmt = DeleteStmt(
        table = "users",
        where = Some(BinaryOp(ColumnRef("id"), BinaryOperator.Eq, Literal(1)))
      )
      val rendered = dialect.renderDelete(stmt)
      assertTrue(
        rendered.sql.contains("DELETE FROM"),
        rendered.sql.contains("WHERE"),
        rendered.params == List(1)
      )
    },

    test("delete all rows") {
      val stmt = DeleteStmt(table = "users")
      val rendered = dialect.renderDelete(stmt)
      assertTrue(
        rendered.sql.contains("DELETE FROM"),
        !rendered.sql.contains("WHERE")
      )
    }
  )

  /** 测试 CREATE TABLE 的数据类型 */
  def testCreateTableDataTypes(dialect: Dialect, expectedTypes: Map[DataType, String]): Spec[Any, Nothing] =
    suite("Data Types")(
      expectedTypes.map { case (dataType, expectedSqlType) =>
        test(s"maps $dataType to $expectedSqlType") {
          val stmt = CreateTableStmt(
            table = "test_table",
            columns = List(ColumnDef("col1", dataType)),
            primaryKey = Some(List("col1"))
          )
          val rendered = dialect.renderCreateTable(stmt)
          assertTrue(
            rendered.sql.contains(expectedSqlType)
          )
        }
      }.toList*
    )

  /** 测试 RETURNING 子句 */
  def testReturning(dialect: Dialect, expectedReturning: String): TestResult = {
    val stmt = InsertStmt(
      table = "users",
      columns = List("name"),
      values = List(List(Literal("Alice"))),
      returning = Some(List("id"))
    )
    val rendered = dialect.renderInsert(stmt)
    assertTrue(
      rendered.sql.contains(expectedReturning)
    )
  }

  /** 测试 ON CONFLICT DO NOTHING */
  def testOnConflictDoNothing(dialect: Dialect): TestResult = {
    val stmt = InsertStmt(
      table = "users",
      columns = List("email", "name"),
      values = List(List(Literal("alice@example.com"), Literal("Alice"))),
      upsert = Some(UpsertClause.OnConflict(
        conflictColumns = List("email"),
        action = ConflictAction.DoNothing
      ))
    )
    val rendered = dialect.renderInsert(stmt)
    assertTrue(
      rendered.sql.contains("ON CONFLICT"),
      rendered.sql.contains("DO NOTHING")
    )
  }

  /** 测试 ON CONFLICT DO UPDATE */
  def testOnConflictDoUpdate(dialect: Dialect): TestResult = {
    val stmt = InsertStmt(
      table = "users",
      columns = List("email", "name"),
      values = List(List(Literal("alice@example.com"), Literal("Alice"))),
      upsert = Some(UpsertClause.OnConflict(
        conflictColumns = List("email"),
        action = ConflictAction.DoUpdate(List(("name", Literal("Alice Updated"))))
      ))
    )
    val rendered = dialect.renderInsert(stmt)
    assertTrue(
      rendered.sql.contains("ON CONFLICT"),
      rendered.sql.contains("DO UPDATE")
    )
  }

  /** 测试 ON DUPLICATE KEY UPDATE */
  def testOnDuplicateKeyUpdate(dialect: Dialect): TestResult = {
    val stmt = InsertStmt(
      table = "users",
      columns = List("email", "name"),
      values = List(List(Literal("alice@example.com"), Literal("Alice"))),
      upsert = Some(UpsertClause.OnDuplicateKeyUpdate(
        assignments = List(("name", Literal("Alice Updated")))
      ))
    )
    val rendered = dialect.renderInsert(stmt)
    assertTrue(
      rendered.sql.contains("ON DUPLICATE KEY UPDATE")
    )
  }

  /** 测试 NULLS FIRST/LAST 支持 */
  def testNullsHandling(dialect: Dialect, supported: Boolean): TestResult = {
    val stmt = SelectStmt(
      columns = List(AllColumns()),
      from = TableRef("users"),
      orderBy = List(OrderByClause(ColumnRef("email"), nullsHandling = NullsHandling.NullsFirst))
    )
    if supported then
      val rendered = dialect.renderSelect(stmt)
      assertTrue(rendered.sql.contains("NULLS FIRST"))
    else
      assertTrue(true)  // Handled by exception test
  }

  // ========== 数据类型映射 ==========

  val H2DataTypes = Map(
    DataType.Integer -> "INTEGER",
    DataType.BigInt -> "BIGINT",
    DataType.SmallInt -> "SMALLINT",
    DataType.Decimal(10, 2) -> "DECIMAL(10, 2)",
    DataType.Real -> "REAL",
    DataType.DoublePrecision -> "DOUBLE PRECISION",
    DataType.Boolean -> "BOOLEAN",
    DataType.Varchar(255) -> "VARCHAR(255)",
    DataType.Text -> "CLOB",
    DataType.Date -> "DATE",
    DataType.Time -> "TIME",
    DataType.Timestamp -> "TIMESTAMP",
    DataType.TimestampWithTimezone -> "TIMESTAMP WITH TIME ZONE",
    DataType.Uuid -> "UUID",
    DataType.Bytea -> "BINARY",
    DataType.Json -> "JSON",
    DataType.Jsonb -> "JSON"
  )

  val PostgresDataTypes = Map(
    DataType.Integer -> "INTEGER",
    DataType.BigInt -> "BIGINT",
    DataType.SmallInt -> "SMALLINT",
    DataType.Decimal(10, 2) -> "DECIMAL(10, 2)",
    DataType.Real -> "REAL",
    DataType.DoublePrecision -> "DOUBLE PRECISION",
    DataType.Boolean -> "BOOLEAN",
    DataType.Varchar(255) -> "VARCHAR(255)",
    DataType.Text -> "TEXT",
    DataType.Date -> "DATE",
    DataType.Time -> "TIME",
    DataType.Timestamp -> "TIMESTAMP",
    DataType.TimestampWithTimezone -> "TIMESTAMP WITH TIME ZONE",
    DataType.Uuid -> "UUID",
    DataType.Bytea -> "BYTEA",
    DataType.Json -> "JSON",
    DataType.Jsonb -> "JSONB"
  )

  val MySQLDataTypes = Map(
    DataType.Integer -> "INT",
    DataType.BigInt -> "BIGINT",
    DataType.SmallInt -> "SMALLINT",
    DataType.Decimal(10, 2) -> "DECIMAL(10, 2)",
    DataType.Real -> "FLOAT",
    DataType.DoublePrecision -> "DOUBLE",
    DataType.Boolean -> "BOOLEAN",
    DataType.Varchar(255) -> "VARCHAR(255)",
    DataType.Text -> "TEXT",
    DataType.Date -> "DATE",
    DataType.Time -> "TIME",
    DataType.Timestamp -> "TIMESTAMP",
    DataType.TimestampWithTimezone -> "TIMESTAMP",
    DataType.Uuid -> "CHAR(36)",
    DataType.Bytea -> "BLOB",
    DataType.Json -> "JSON",
    DataType.Jsonb -> "JSON"
  )

  val SQLiteDataTypes = Map(
    DataType.Integer -> "INTEGER",
    DataType.BigInt -> "INTEGER",
    DataType.SmallInt -> "INTEGER",
    DataType.Decimal(10, 2) -> "REAL",
    DataType.Real -> "REAL",
    DataType.DoublePrecision -> "REAL",
    DataType.Boolean -> "INTEGER",
    DataType.Varchar(255) -> "TEXT",
    DataType.Text -> "TEXT",
    DataType.Date -> "TEXT",
    DataType.Time -> "TEXT",
    DataType.Timestamp -> "TEXT",
    DataType.TimestampWithTimezone -> "TEXT",
    DataType.Uuid -> "TEXT",
    DataType.Bytea -> "BLOB",
    DataType.Json -> "TEXT",
    DataType.Jsonb -> "TEXT"
  )

  // ========== DDL 测试方法 ==========

  /** ALTER TABLE - ADD COLUMN */
  def testAlterTableAddColumn(dialect: Dialect): Spec[Any, Nothing] = suite("ADD COLUMN")(
    test("add simple column") {
      val stmt = AlterTableStmt(
        table = "users",
        operation = AddColumnOp(ColumnDef("email", DataType.Varchar(255)))
      )
      val rendered = dialect.renderAlterTable(stmt)
      val tableName = dialect.quoteIdentifier("users")
      val colName = dialect.quoteIdentifier("email")
      assertTrue(
        rendered.sql.contains("ALTER TABLE"),
        rendered.sql.contains(tableName),
        rendered.sql.contains("ADD COLUMN"),
        rendered.sql.contains(colName)
      )
    },

    test("add NOT NULL column") {
      val stmt = AlterTableStmt(
        table = "users",
        operation = AddColumnOp(ColumnDef("email", DataType.Varchar(255), nullable = false))
      )
      val rendered = dialect.renderAlterTable(stmt)
      assertTrue(
        rendered.sql.contains("NOT NULL")
      )
    },

    test("add column with default value") {
      val stmt = AlterTableStmt(
        table = "users",
        operation = AddColumnOp(ColumnDef(
          name = "status",
          dataType = DataType.Varchar(50),
          defaultValue = Some(Literal("active"))
        ))
      )
      val rendered = dialect.renderAlterTable(stmt)
      assertTrue(
        rendered.sql.contains("DEFAULT")
      )
    }
  )

  /** ALTER TABLE - DROP COLUMN */
  def testAlterTableDropColumn(dialect: Dialect): Spec[Any, Nothing] = suite("DROP COLUMN")(
    test("drop column") {
      val stmt = AlterTableStmt(
        table = "users",
        operation = DropColumnOp("email")
      )
      val rendered = dialect.renderAlterTable(stmt)
      val tableName = dialect.quoteIdentifier("users")
      val colName = dialect.quoteIdentifier("email")
      assertTrue(
        rendered.sql.contains("ALTER TABLE"),
        rendered.sql.contains(tableName),
        rendered.sql.contains("DROP COLUMN"),
        rendered.sql.contains(colName)
      )
    }
  )

  /** ALTER TABLE - ALTER COLUMN */
  def testAlterTableAlterColumn(dialect: Dialect): Spec[Any, Nothing] = suite("ALTER COLUMN")(
    test("alter column type") {
      // SQLite does not support ALTER COLUMN
      if dialect.name == "SQLite" then
        val stmt = AlterTableStmt(
          table = "users",
          operation = AlterColumnOp(ColumnDef("age", DataType.BigInt))
        )
        val result = try {
          dialect.renderAlterTable(stmt)
          false
        } catch {
          case _: UnsupportedOperationException => true
          case _: Throwable => false
        }
        assertTrue(result)
      else
        val stmt = AlterTableStmt(
          table = "users",
          operation = AlterColumnOp(ColumnDef("age", DataType.BigInt))
        )
        val rendered = dialect.renderAlterTable(stmt)
        val tableName = dialect.quoteIdentifier("users")
        val colName = dialect.quoteIdentifier("age")
        assertTrue(
          rendered.sql.contains("ALTER TABLE"),
          rendered.sql.contains(tableName),
          rendered.sql.contains("ALTER COLUMN") || rendered.sql.contains("MODIFY COLUMN"),
          rendered.sql.contains(colName)
        )
    }
  )

  /** ALTER TABLE - PRIMARY KEY */
  def testAlterTablePrimaryKey(dialect: Dialect): Spec[Any, Nothing] = suite("PRIMARY KEY")(
    test("add primary key") {
      // SQLite does not support ADD PRIMARY KEY
      if dialect.name == "SQLite" then
        val stmt = AlterTableStmt(
          table = "users",
          operation = AddPrimaryKeyOp(List("id"))
        )
        val result = try {
          dialect.renderAlterTable(stmt)
          false
        } catch {
          case _: UnsupportedOperationException => true
          case _: Throwable => false
        }
        assertTrue(result)
      else
        val stmt = AlterTableStmt(
          table = "users",
          operation = AddPrimaryKeyOp(List("id"))
        )
        val rendered = dialect.renderAlterTable(stmt)
        assertTrue(
          rendered.sql.contains("ADD PRIMARY KEY")
        )
    },

    test("drop primary key") {
      // SQLite does not support DROP PRIMARY KEY
      if dialect.name == "SQLite" then
        val stmt = AlterTableStmt(
          table = "users",
          operation = DropPrimaryKeyOp()
        )
        val result = try {
          dialect.renderAlterTable(stmt)
          false
        } catch {
          case _: UnsupportedOperationException => true
          case _: Throwable => false
        }
        assertTrue(result)
      else
        val stmt = AlterTableStmt(
          table = "users",
          operation = DropPrimaryKeyOp()
        )
        val rendered = dialect.renderAlterTable(stmt)
        assertTrue(
          rendered.sql.contains("DROP") &&
          (rendered.sql.contains("PRIMARY KEY") || rendered.sql.contains("CONSTRAINT"))
        )
    }
  )

  /** DROP TABLE */
  def testDropTable(dialect: Dialect): Spec[Any, Nothing] = suite("DROP TABLE")(
    test("simple drop table") {
      val stmt = DropTableStmt(table = "users")
      val rendered = dialect.renderDropTable(stmt)
      val tableName = dialect.quoteIdentifier("users")
      assertTrue(
        rendered.sql == s"DROP TABLE $tableName"
      )
    },

    test("drop table if exists") {
      val stmt = DropTableStmt(table = "users", ifExists = true)
      val rendered = dialect.renderDropTable(stmt)
      assertTrue(
        rendered.sql.contains("DROP TABLE"),
        rendered.sql.contains("IF EXISTS")
      )
    }
  )

  /** TRUNCATE TABLE */
  def testTruncateTable(dialect: Dialect): Spec[Any, Nothing] = suite("TRUNCATE TABLE")(
    test("truncate table") {
      val stmt = TruncateTableStmt(table = "users")
      val rendered = dialect.renderTruncateTable(stmt)
      val tableName = dialect.quoteIdentifier("users")
      assertTrue(
        rendered.sql.contains("TRUNCATE TABLE") || rendered.sql.contains("DELETE FROM"),
        rendered.sql.contains(tableName)
      )
    }
  )

  /** CREATE INDEX */
  def testCreateIndex(dialect: Dialect): Spec[Any, Nothing] = suite("CREATE INDEX")(
    test("simple index") {
      val stmt = CreateIndexStmt(
        name = "idx_users_email",
        table = "users",
        columns = List("email")
      )
      val rendered = dialect.renderCreateIndex(stmt)
      val idxName = dialect.quoteIdentifier("idx_users_email")
      val tableName = dialect.quoteIdentifier("users")
      val colName = dialect.quoteIdentifier("email")
      assertTrue(
        rendered.sql.contains("CREATE INDEX"),
        rendered.sql.contains(idxName) || rendered.sql.contains("idx_users_email"),
        rendered.sql.contains(tableName),
        rendered.sql.contains(colName)
      )
    },

    test("unique index") {
      val stmt = CreateIndexStmt(
        name = "idx_users_email",
        table = "users",
        columns = List("email"),
        unique = true
      )
      val rendered = dialect.renderCreateIndex(stmt)
      assertTrue(
        rendered.sql.contains("CREATE UNIQUE INDEX")
      )
    },

    test("multi-column index") {
      val stmt = CreateIndexStmt(
        name = "idx_users_name_age",
        table = "users",
        columns = List("first_name", "last_name")
      )
      val rendered = dialect.renderCreateIndex(stmt)
      val firstName = dialect.quoteIdentifier("first_name")
      val lastName = dialect.quoteIdentifier("last_name")
      assertTrue(
        rendered.sql.contains(firstName),
        rendered.sql.contains(lastName)
      )
    },

    test("index if not exists") {
      // MySQL does not support IF NOT EXISTS for CREATE INDEX
      if dialect.name == "MySQL" then
        val stmt = CreateIndexStmt(
          name = "idx_users_email",
          table = "users",
          columns = List("email"),
          ifNotExists = true
        )
        val rendered = dialect.renderCreateIndex(stmt)
        assertTrue(
          rendered.sql.contains("CREATE INDEX")  // MySQL ignores ifNotExists
        )
      else
        val stmt = CreateIndexStmt(
          name = "idx_users_email",
          table = "users",
          columns = List("email"),
          ifNotExists = true
        )
        val rendered = dialect.renderCreateIndex(stmt)
        assertTrue(
          rendered.sql.contains("IF NOT EXISTS")
        )
    }
  )

  /** DROP INDEX */
  def testDropIndex(dialect: Dialect): Spec[Any, Nothing] = suite("DROP INDEX")(
    test("simple drop index") {
      // MySQL requires table name for DROP INDEX
      if dialect.name == "MySQL" then
        val stmt = DropIndexStmt(name = "idx_users_email", table = Some("users"))
        val rendered = dialect.renderDropIndex(stmt)
        assertTrue(
          rendered.sql.contains("DROP INDEX"),
          rendered.sql.contains("ON")
        )
      else
        val stmt = DropIndexStmt(name = "idx_users_email")
        val rendered = dialect.renderDropIndex(stmt)
        assertTrue(
          rendered.sql.contains("DROP INDEX")
        )
    },

    test("drop index if exists") {
      // MySQL requires table name and does not support IF EXISTS
      if dialect.name == "MySQL" then
        val stmt = DropIndexStmt(name = "idx_users_email", table = Some("users"), ifExists = false)
        val rendered = dialect.renderDropIndex(stmt)
        assertTrue(
          rendered.sql.contains("DROP INDEX")
        )
      else
        val stmt = DropIndexStmt(name = "idx_users_email", ifExists = true)
        val rendered = dialect.renderDropIndex(stmt)
        assertTrue(
          rendered.sql.contains("DROP INDEX"),
          rendered.sql.contains("IF EXISTS")
        )
    },

    test("drop index with table name (MySQL)") {
      val stmt = DropIndexStmt(name = "idx_users_email", table = Some("users"))
      val rendered = dialect.renderDropIndex(stmt)
      // MySQL 需要 ON table_name
      if dialect.name == "MySQL" then
        assertTrue(rendered.sql.contains("ON"))
      else
        assertTrue(rendered.sql.contains("DROP INDEX"))
    }
  )
}
