package sorm.unit

import zio.test.*
import zio.test.Assertion.*
import sorm.ast.*
import sorm.query.Query
import sorm.dialect.H2Dialect
import sorm.annotation.{table, column, pk, autoIncrement}
import sorm.codec.{Decoder, FieldEncoder}

/**
 * DSL 到 AST 翻译单元测试
 *
 * 测试模块: DSL -> AST 翻译
 * 测试原则: 只测试 DSL 生成的 AST 结构，不测试 SQL 渲染
 *
 * 测试维度:
 * 1. TableQuery.stmt - 基础 SELECT
 * 2. FilteredQuery.stmt - WHERE 条件
 * 3. SortedQuery.stmt - ORDER BY
 * 4. LimitedQuery.stmt - LIMIT/OFFSET
 * 5. DistinctQuery.stmt - DISTINCT
 * 6. InsertAction.stmt - INSERT
 * 7. UpdateAction.stmt - UPDATE
 * 8. DeleteAction.stmt - DELETE
 */
object DslToAstSpec extends ZIOSpecDefault {

  // 测试用实体
  @table("USERS")
  case class User(
    @pk @autoIncrement @column("ID") id: Long,
    @column("NAME") name: String,
    @column("AGE") age: Int,
    @column("EMAIL") email: Option[String]
  ) derives Decoder, FieldEncoder

  @table("PRODUCTS")
  case class Product(
    @pk @autoIncrement @column("ID") id: Long,
    @column("NAME") name: String,
    @column("PRICE") price: BigDecimal
  ) derives Decoder, FieldEncoder

  @table("ORDERS")
  case class Order(
    @pk @autoIncrement @column("ID") id: Long,
    @column("USER_ID") userId: Long,
    @column("TOTAL") total: BigDecimal
  ) derives Decoder, FieldEncoder

  val query = Query.h2

  override def spec = suite("DslToAstSpec")(
    // ========== SELECT AST ==========
    suite("SELECT AST")(
      test("query[T] generates SelectStmt with all columns") {
        val stmt = query[User].stmt
        assertTrue(
          stmt.columns.length == 4,
          stmt.from.isInstanceOf[TableRef],
          stmt.from.asInstanceOf[TableRef].name == "USERS",
          stmt.where.isEmpty,
          stmt.orderBy.isEmpty,
          stmt.limit.isEmpty,
          stmt.offset.isEmpty,
          stmt.distinct == false
        )
      },

      test("filter generates WHERE clause") {
        val stmt = query[User].filter(_.age > 18).stmt
        assertTrue(
          stmt.where.isDefined,
          stmt.where.get.isInstanceOf[BinaryOp]
        )
      },

      test("multiple filters combine with AND") {
        val stmt = query[User].filter(u => u.age > 18 && u.age < 65).stmt
        val where = stmt.where.get.asInstanceOf[BinaryOp]
        assertTrue(
          where.op == BinaryOperator.And,
          where.left.isInstanceOf[BinaryOp],
          where.right.isInstanceOf[BinaryOp]
        )
      },

      test("sortBy generates ORDER BY ASC") {
        val stmt = query[User].sortBy(_.age).stmt
        assertTrue(
          stmt.orderBy.length == 1,
          stmt.orderBy.head.direction == SortDirection.Asc
        )
      },

      test("sortByDesc generates ORDER BY DESC") {
        val stmt = query[User].sortByDesc(_.age).stmt
        assertTrue(
          stmt.orderBy.length == 1,
          stmt.orderBy.head.direction == SortDirection.Desc
        )
      },

      test("sortByNullsFirst generates NULLS FIRST") {
        val stmt = query[User].sortByNullsFirst(_.email).stmt
        assertTrue(
          stmt.orderBy.head.nullsHandling == NullsHandling.NullsFirst
        )
      },

      test("sortByNullsLast generates NULLS LAST") {
        val stmt = query[User].sortByNullsLast(_.email).stmt
        assertTrue(
          stmt.orderBy.head.nullsHandling == NullsHandling.NullsLast
        )
      },

      test("take generates LIMIT") {
        val stmt = query[User].take(10).stmt
        assertTrue(
          stmt.limit == Some(10),
          stmt.offset.isEmpty
        )
      },

      test("drop generates OFFSET") {
        val stmt = query[User].drop(5).stmt
        assertTrue(
          stmt.offset == Some(5),
          stmt.limit.isEmpty
        )
      },

      test("take and drop generate LIMIT and OFFSET") {
        val stmt = query[User].take(10).drop(5).stmt
        assertTrue(
          stmt.limit == Some(10),
          stmt.offset == Some(5)
        )
      },

      test("distinct generates DISTINCT") {
        val stmt = query[User].distinct.stmt
        assertTrue(stmt.distinct == true)
      },

      test("map single field generates single column projection") {
        val stmt = query[User].map(_.name).stmt
        assertTrue(
          stmt.columns.length == 1
        )
      },

      test("map tuple generates multiple column projection") {
        val stmt = query[User].map(u => (u.name, u.age)).stmt
        assertTrue(
          stmt.columns.length == 2
        )
      },

      test("filter then map preserves WHERE") {
        val stmt = query[User].filter(_.age > 18).map(_.name).stmt
        assertTrue(
          stmt.where.isDefined,
          stmt.columns.length == 1
        )
      },

      test("chained operations generate correct AST") {
        val stmt = query[User]
          .filter(_.age >= 18)
          .sortBy(_.name)
          .take(10)
          .drop(5)
          .stmt
        assertTrue(
          stmt.where.isDefined,
          stmt.orderBy.nonEmpty,
          stmt.limit == Some(10),
          stmt.offset == Some(5)
        )
      }
    ),

    // ========== INSERT AST ==========
    suite("INSERT AST")(
      test("insert single generates InsertStmt") {
        val action = query[Product].insert(Product(0, "Widget", BigDecimal("99.99")))
        val stmt = action.stmt
        assertTrue(
          stmt.table == "PRODUCTS",
          stmt.columns.contains("NAME"),
          stmt.columns.contains("PRICE"),
          !stmt.columns.contains("ID"), // auto-increment excluded
          stmt.values.length == 1
        )
      },

      test("insertAll generates multi-row InsertStmt") {
        val products = List(
          Product(0, "A", BigDecimal("1.00")),
          Product(0, "B", BigDecimal("2.00")),
          Product(0, "C", BigDecimal("3.00"))
        )
        val action = query[Product].insertAll(products)
        val stmt = action.stmt
        assertTrue(
          stmt.values.length == 3,
          stmt.values.head.length == 2 // NAME, PRICE
        )
      },

      test("insertAll empty list generates empty values") {
        val action = query[Product].insertAll(List.empty)
        val stmt = action.stmt
        assertTrue(stmt.values.isEmpty)
      }
    ),

    // ========== UPDATE AST ==========
    suite("UPDATE AST")(
      test("update generates UpdateStmt with assignments") {
        val action = query[User].filter(_.id == 1L).update(u => u.copy(age = 26))
        val stmt = action.stmt
        assertTrue(
          stmt.table == "USERS",
          stmt.assignments.nonEmpty,
          stmt.where.isDefined
        )
      },

      test("update multiple fields generates multiple assignments") {
        val action = query[User].filter(_.id == 1L).update(u => u.copy(name = "NewName", age = 30))
        val stmt = action.stmt
        assertTrue(
          stmt.assignments.length == 2
        )
      },

      test("update without filter generates UPDATE without WHERE") {
        val action = query[User].update(u => u.copy(age = 100))
        val stmt = action.stmt
        assertTrue(
          stmt.where.isEmpty
        )
      }
    ),

    // ========== DELETE AST ==========
    suite("DELETE AST")(
      test("delete without filter generates DELETE without WHERE") {
        val action = query[User].delete
        val stmt = action.stmt
        assertTrue(
          stmt.table == "USERS",
          stmt.where.isEmpty
        )
      },

      test("delete with filter generates DELETE with WHERE") {
        val action = query[User].filter(_.id == 1L).delete
        val stmt = action.stmt
        assertTrue(
          stmt.where.isDefined
        )
      }
    ),

    // ========== Expression AST ==========
    suite("Expression AST")(
      test("equals generates Eq operator") {
        val stmt = query[User].filter(_.name == "Alice").stmt
        val where = stmt.where.get.asInstanceOf[BinaryOp]
        assertTrue(where.op == BinaryOperator.Eq)
      },

      test("not equals generates Ne operator") {
        val stmt = query[User].filter(_.name != "Alice").stmt
        val where = stmt.where.get.asInstanceOf[BinaryOp]
        assertTrue(where.op == BinaryOperator.Ne)
      },

      test("greater than generates Gt operator") {
        val stmt = query[User].filter(_.age > 18).stmt
        val where = stmt.where.get.asInstanceOf[BinaryOp]
        assertTrue(where.op == BinaryOperator.Gt)
      },

      test("greater or equal generates Ge operator") {
        val stmt = query[User].filter(_.age >= 18).stmt
        val where = stmt.where.get.asInstanceOf[BinaryOp]
        assertTrue(where.op == BinaryOperator.Ge)
      },

      test("less than generates Lt operator") {
        val stmt = query[User].filter(_.age < 18).stmt
        val where = stmt.where.get.asInstanceOf[BinaryOp]
        assertTrue(where.op == BinaryOperator.Lt)
      },

      test("less or equal generates Le operator") {
        val stmt = query[User].filter(_.age <= 18).stmt
        val where = stmt.where.get.asInstanceOf[BinaryOp]
        assertTrue(where.op == BinaryOperator.Le)
      },

      test("AND generates And operator") {
        val stmt = query[User].filter(u => u.age > 18 && u.age < 65).stmt
        val where = stmt.where.get.asInstanceOf[BinaryOp]
        assertTrue(where.op == BinaryOperator.And)
      },

      test("OR generates Or operator") {
        val stmt = query[User].filter(u => u.age < 18 || u.age > 65).stmt
        val where = stmt.where.get.asInstanceOf[BinaryOp]
        assertTrue(where.op == BinaryOperator.Or)
      },

      test("startsWith generates Like with prefix pattern") {
        val stmt = query[User].filter(_.name.startsWith("A")).stmt
        val where = stmt.where.get.asInstanceOf[BinaryOp]
        assertTrue(where.op == BinaryOperator.Like)
      },

      test("endsWith generates Like with suffix pattern") {
        val stmt = query[User].filter(_.name.endsWith("e")).stmt
        val where = stmt.where.get.asInstanceOf[BinaryOp]
        assertTrue(where.op == BinaryOperator.Like)
      },

      test("contains generates Like with infix pattern") {
        val stmt = query[User].filter(_.name.contains("lic")).stmt
        val where = stmt.where.get.asInstanceOf[BinaryOp]
        assertTrue(where.op == BinaryOperator.Like)
      }
    ),

    // ========== Aggregate AST ==========
    suite("Aggregate AST")(
      test("count generates COUNT(*)") {
        val stmt = query[User].count.stmt
        assertTrue(
          stmt.columns.exists {
            case ExprColumn(Count(_, _), _) => true
            case _ => false
          }
        )
      },

      test("sum generates SUM with column") {
        val stmt = query[User].sum(_.age).stmt
        assertTrue(
          stmt.columns.exists {
            case ExprColumn(Sum(_), _) => true
            case _ => false
          }
        )
      },

      test("avg generates AVG with column") {
        val stmt = query[User].avg(_.age).stmt
        assertTrue(
          stmt.columns.exists {
            case ExprColumn(Avg(_), _) => true
            case _ => false
          }
        )
      },

      test("min generates MIN with column") {
        val stmt = query[User].min(_.age).stmt
        assertTrue(
          stmt.columns.exists {
            case ExprColumn(Min(_), _) => true
            case _ => false
          }
        )
      },

      test("max generates MAX with column") {
        val stmt = query[User].max(_.age).stmt
        assertTrue(
          stmt.columns.exists {
            case ExprColumn(Max(_), _) => true
            case _ => false
          }
        )
      },

      test("groupBy generates GROUP BY clause") {
        val stmt = query[User].groupBy(_.age).count.stmt
        assertTrue(
          stmt.groupBy.nonEmpty
        )
      },

      test("filter then aggregate preserves WHERE") {
        val stmt = query[User].filter(_.age >= 18).count.stmt
        assertTrue(
          stmt.where.isDefined
        )
      }
    ),

    // ========== JOIN AST ==========
    suite("JOIN AST")(
      test("join generates JoinClause") {
        val stmt = query[User].join(query[Order]).on((u, o) => u.id == o.userId).stmt
        assertTrue(
          stmt.from.isInstanceOf[JoinClause]
        )
      },

      test("leftJoin generates LEFT JoinType") {
        val stmt = query[User].leftJoin(query[Order]).on((u, o) => u.id == o.userId).stmt
        val join = stmt.from.asInstanceOf[JoinClause]
        assertTrue(join.joinType == JoinType.Left)
      },

      test("rightJoin generates RIGHT JoinType") {
        val stmt = query[User].rightJoin(query[Order]).on((u, o) => u.id == o.userId).stmt
        val join = stmt.from.asInstanceOf[JoinClause]
        assertTrue(join.joinType == JoinType.Right)
      }
    )
  )
}
