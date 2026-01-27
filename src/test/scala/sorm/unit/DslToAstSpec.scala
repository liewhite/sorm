package sorm.unit

import munit.FunSuite
import sorm.ast.*
import sorm.query.DBContext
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
class DslToAstSpec extends FunSuite {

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

  val ctx = DBContext.h2

  // ========== SELECT AST ==========

  test("SELECT AST - ctx.table[T] generates SelectStmt with all columns") {
    val stmt = ctx.table[User].stmt
    assertEquals(stmt.columns.length, 4)
    assert(stmt.from.isInstanceOf[TableRef])
    assertEquals(stmt.from.asInstanceOf[TableRef].name, "USERS")
    assert(stmt.where.isEmpty)
    assert(stmt.orderBy.isEmpty)
    assert(stmt.limit.isEmpty)
    assert(stmt.offset.isEmpty)
    assertEquals(stmt.distinct, false)
  }

  test("SELECT AST - filter generates WHERE clause") {
    val stmt = ctx.table[User].filter(_.age > 18).stmt
    assert(stmt.where.isDefined)
    assert(stmt.where.get.isInstanceOf[BinaryOp])
  }

  test("SELECT AST - multiple filters combine with AND") {
    val stmt = ctx.table[User].filter(u => u.age > 18 && u.age < 65).stmt
    val where = stmt.where.get.asInstanceOf[BinaryOp]
    assertEquals(where.op, BinaryOperator.And)
    assert(where.left.isInstanceOf[BinaryOp])
    assert(where.right.isInstanceOf[BinaryOp])
  }

  test("SELECT AST - sortBy generates ORDER BY ASC") {
    val stmt = ctx.table[User].sortBy(_.age).stmt
    assertEquals(stmt.orderBy.length, 1)
    assertEquals(stmt.orderBy.head.direction, SortDirection.Asc)
  }

  test("SELECT AST - sortByDesc generates ORDER BY DESC") {
    val stmt = ctx.table[User].sortByDesc(_.age).stmt
    assertEquals(stmt.orderBy.length, 1)
    assertEquals(stmt.orderBy.head.direction, SortDirection.Desc)
  }

  test("SELECT AST - sortByNullsFirst generates NULLS FIRST") {
    val stmt = ctx.table[User].sortByNullsFirst(_.email).stmt
    assertEquals(stmt.orderBy.head.nullsHandling, NullsHandling.NullsFirst)
  }

  test("SELECT AST - sortByNullsLast generates NULLS LAST") {
    val stmt = ctx.table[User].sortByNullsLast(_.email).stmt
    assertEquals(stmt.orderBy.head.nullsHandling, NullsHandling.NullsLast)
  }

  test("SELECT AST - take generates LIMIT") {
    val stmt = ctx.table[User].take(10).stmt
    assertEquals(stmt.limit, Some(10))
    assert(stmt.offset.isEmpty)
  }

  test("SELECT AST - drop generates OFFSET") {
    val stmt = ctx.table[User].drop(5).stmt
    assertEquals(stmt.offset, Some(5))
    assert(stmt.limit.isEmpty)
  }

  test("SELECT AST - take and drop generate LIMIT and OFFSET") {
    val stmt = ctx.table[User].take(10).drop(5).stmt
    assertEquals(stmt.limit, Some(10))
    assertEquals(stmt.offset, Some(5))
  }

  test("SELECT AST - distinct generates DISTINCT") {
    val stmt = ctx.table[User].distinct.stmt
    assertEquals(stmt.distinct, true)
  }

  test("SELECT AST - map single field generates single column projection") {
    val stmt = ctx.table[User].map(_.name).stmt
    assertEquals(stmt.columns.length, 1)
  }

  test("SELECT AST - map tuple generates multiple column projection") {
    val stmt = ctx.table[User].map(u => (u.name, u.age)).stmt
    assertEquals(stmt.columns.length, 2)
  }

  test("SELECT AST - filter then map preserves WHERE") {
    val stmt = ctx.table[User].filter(_.age > 18).map(_.name).stmt
    assert(stmt.where.isDefined)
    assertEquals(stmt.columns.length, 1)
  }

  test("SELECT AST - chained operations generate correct AST") {
    val stmt = ctx.table[User]
      .filter(_.age >= 18)
      .sortBy(_.name)
      .take(10)
      .drop(5)
      .stmt
    assert(stmt.where.isDefined)
    assert(stmt.orderBy.nonEmpty)
    assertEquals(stmt.limit, Some(10))
    assertEquals(stmt.offset, Some(5))
  }

  // ========== INSERT AST ==========

  test("INSERT AST - insert single generates InsertStmt") {
    val action = ctx.table[Product].insert(Product(0, "Widget", BigDecimal("99.99")))
    val stmt = action.stmt
    assertEquals(stmt.table, "PRODUCTS")
    assert(stmt.columns.contains("NAME"))
    assert(stmt.columns.contains("PRICE"))
    assert(!stmt.columns.contains("ID")) // auto-increment excluded
    assertEquals(stmt.values.length, 1)
  }

  test("INSERT AST - insertAll generates multi-row InsertStmt") {
    val products = List(
      Product(0, "A", BigDecimal("1.00")),
      Product(0, "B", BigDecimal("2.00")),
      Product(0, "C", BigDecimal("3.00"))
    )
    val action = ctx.table[Product].insertAll(products)
    val stmt = action.stmt
    assertEquals(stmt.values.length, 3)
    assertEquals(stmt.values.head.length, 2) // NAME, PRICE
  }

  test("INSERT AST - insertAll empty list generates empty values") {
    val action = ctx.table[Product].insertAll(List.empty)
    val stmt = action.stmt
    assert(stmt.values.isEmpty)
  }

  // ========== UPDATE AST ==========

  test("UPDATE AST - update generates UpdateStmt with assignments") {
    val action = ctx.table[User].filter(_.id == 1L).update(u => u.copy(age = 26))
    val stmt = action.stmt
    assertEquals(stmt.table, "USERS")
    assert(stmt.assignments.nonEmpty)
    assert(stmt.where.isDefined)
  }

  test("UPDATE AST - update multiple fields generates multiple assignments") {
    val action = ctx.table[User].filter(_.id == 1L).update(u => u.copy(name = "NewName", age = 30))
    val stmt = action.stmt
    assertEquals(stmt.assignments.length, 2)
  }

  test("UPDATE AST - update without filter generates UPDATE without WHERE") {
    val action = ctx.table[User].update(u => u.copy(age = 100))
    val stmt = action.stmt
    assert(stmt.where.isEmpty)
  }

  // ========== DELETE AST ==========

  test("DELETE AST - delete without filter generates DELETE without WHERE") {
    val action = ctx.table[User].delete
    val stmt = action.stmt
    assertEquals(stmt.table, "USERS")
    assert(stmt.where.isEmpty)
  }

  test("DELETE AST - delete with filter generates DELETE with WHERE") {
    val action = ctx.table[User].filter(_.id == 1L).delete
    val stmt = action.stmt
    assert(stmt.where.isDefined)
  }

  // ========== Expression AST ==========

  test("Expression AST - equals generates Eq operator") {
    val stmt = ctx.table[User].filter(_.name == "Alice").stmt
    val where = stmt.where.get.asInstanceOf[BinaryOp]
    assertEquals(where.op, BinaryOperator.Eq)
  }

  test("Expression AST - not equals generates Ne operator") {
    val stmt = ctx.table[User].filter(_.name != "Alice").stmt
    val where = stmt.where.get.asInstanceOf[BinaryOp]
    assertEquals(where.op, BinaryOperator.Ne)
  }

  test("Expression AST - greater than generates Gt operator") {
    val stmt = ctx.table[User].filter(_.age > 18).stmt
    val where = stmt.where.get.asInstanceOf[BinaryOp]
    assertEquals(where.op, BinaryOperator.Gt)
  }

  test("Expression AST - greater or equal generates Ge operator") {
    val stmt = ctx.table[User].filter(_.age >= 18).stmt
    val where = stmt.where.get.asInstanceOf[BinaryOp]
    assertEquals(where.op, BinaryOperator.Ge)
  }

  test("Expression AST - less than generates Lt operator") {
    val stmt = ctx.table[User].filter(_.age < 18).stmt
    val where = stmt.where.get.asInstanceOf[BinaryOp]
    assertEquals(where.op, BinaryOperator.Lt)
  }

  test("Expression AST - less or equal generates Le operator") {
    val stmt = ctx.table[User].filter(_.age <= 18).stmt
    val where = stmt.where.get.asInstanceOf[BinaryOp]
    assertEquals(where.op, BinaryOperator.Le)
  }

  test("Expression AST - AND generates And operator") {
    val stmt = ctx.table[User].filter(u => u.age > 18 && u.age < 65).stmt
    val where = stmt.where.get.asInstanceOf[BinaryOp]
    assertEquals(where.op, BinaryOperator.And)
  }

  test("Expression AST - OR generates Or operator") {
    val stmt = ctx.table[User].filter(u => u.age < 18 || u.age > 65).stmt
    val where = stmt.where.get.asInstanceOf[BinaryOp]
    assertEquals(where.op, BinaryOperator.Or)
  }

  test("Expression AST - startsWith generates Like with prefix pattern") {
    val stmt = ctx.table[User].filter(_.name.startsWith("A")).stmt
    val where = stmt.where.get.asInstanceOf[BinaryOp]
    assertEquals(where.op, BinaryOperator.Like)
  }

  test("Expression AST - endsWith generates Like with suffix pattern") {
    val stmt = ctx.table[User].filter(_.name.endsWith("e")).stmt
    val where = stmt.where.get.asInstanceOf[BinaryOp]
    assertEquals(where.op, BinaryOperator.Like)
  }

  test("Expression AST - contains generates Like with infix pattern") {
    val stmt = ctx.table[User].filter(_.name.contains("lic")).stmt
    val where = stmt.where.get.asInstanceOf[BinaryOp]
    assertEquals(where.op, BinaryOperator.Like)
  }

  // ========== Aggregate AST ==========

  test("Aggregate AST - count generates COUNT(*)") {
    val stmt = ctx.table[User].count.stmt
    assert(stmt.columns.exists {
      case ExprColumn(Count(_, _), _) => true
      case _ => false
    })
  }

  test("Aggregate AST - sum generates SUM with column") {
    val stmt = ctx.table[User].sum(_.age).stmt
    assert(stmt.columns.exists {
      case ExprColumn(Sum(_), _) => true
      case _ => false
    })
  }

  test("Aggregate AST - avg generates AVG with column") {
    val stmt = ctx.table[User].avg(_.age).stmt
    assert(stmt.columns.exists {
      case ExprColumn(Avg(_), _) => true
      case _ => false
    })
  }

  test("Aggregate AST - min generates MIN with column") {
    val stmt = ctx.table[User].min(_.age).stmt
    assert(stmt.columns.exists {
      case ExprColumn(Min(_), _) => true
      case _ => false
    })
  }

  test("Aggregate AST - max generates MAX with column") {
    val stmt = ctx.table[User].max(_.age).stmt
    assert(stmt.columns.exists {
      case ExprColumn(Max(_), _) => true
      case _ => false
    })
  }

  test("Aggregate AST - groupBy generates GROUP BY clause") {
    val stmt = ctx.table[User].groupBy(_.age).count.stmt
    assert(stmt.groupBy.nonEmpty)
  }

  test("Aggregate AST - filter then aggregate preserves WHERE") {
    val stmt = ctx.table[User].filter(_.age >= 18).count.stmt
    assert(stmt.where.isDefined)
  }

  // ========== JOIN AST ==========

  test("JOIN AST - join generates JoinClause") {
    val stmt = ctx.table[User].join(ctx.table[Order]).on((u, o) => u.id == o.userId).stmt
    assert(stmt.from.isInstanceOf[JoinClause])
  }

  test("JOIN AST - leftJoin generates LEFT JoinType") {
    val stmt = ctx.table[User].leftJoin(ctx.table[Order]).on((u, o) => u.id == o.userId).stmt
    val join = stmt.from.asInstanceOf[JoinClause]
    assertEquals(join.joinType, JoinType.Left)
  }

  test("JOIN AST - rightJoin generates RIGHT JoinType") {
    val stmt = ctx.table[User].rightJoin(ctx.table[Order]).on((u, o) => u.id == o.userId).stmt
    val join = stmt.from.asInstanceOf[JoinClause]
    assertEquals(join.joinType, JoinType.Right)
  }
}
