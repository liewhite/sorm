package sorm

import zio.*
import zio.test.*
import zio.test.Assertion.*
import zio.test.TestAspect.*
import sorm.ast.*
import sorm.codec.Decoder
import sorm.dialect.{Dialect, H2Dialect}
import sorm.connection.{DbContext, ConnectionPool, PoolConfig, Transaction}
import sorm.query.QueryExecutor
import javax.sql.DataSource
import java.sql.SQLException
import org.h2.jdbcx.JdbcDataSource

// 测试用 case class
case class TestEntity(
  id: Long,
  name: String,
  value: Int
) derives Decoder

object ExecutorSpec extends ZIOSpecDefault {

  // H2 DataSource
  val dataSourceLayer: ZLayer[Any, Nothing, DataSource] = ZLayer.succeed {
    val ds = new JdbcDataSource()
    ds.setURL("jdbc:h2:mem:executortest;DB_CLOSE_DELAY=-1")
    ds.setUser("sa")
    ds.setPassword("")
    ds
  }

  // DbContext Layer (类型安全)
  val dbContextLayer: ZLayer[DataSource, Nothing, DbContext[H2Dialect.type]] =
    DbContext.layerH2

  // 初始化测试表
  def initDb: ZIO[DbContext[Dialect], SQLException, Unit] = {
    QueryExecutor.executeDDL("""DROP TABLE IF EXISTS "test_entities"""") *>
    QueryExecutor.executeDDL("""
      CREATE TABLE "test_entities" (
        "id" BIGINT AUTO_INCREMENT PRIMARY KEY,
        "name" VARCHAR(255) NOT NULL,
        "value" INT NOT NULL
      )
    """)
  }

  // 插入测试数据
  def insertTestData: ZIO[DbContext[Dialect], SQLException, Unit] = {
    val insert = InsertStmt(
      table = "test_entities",
      columns = List("name", "value"),
      values = List(
        List(Literal(SqlParam("Alice")), Literal(SqlParam(100))),
        List(Literal(SqlParam("Bob")), Literal(SqlParam(200))),
        List(Literal(SqlParam("Charlie")), Literal(SqlParam(300)))
      )
    )
    QueryExecutor.executeInsert(insert).unit
  }

  override def spec = suite("ExecutorSpec")(
    suite("SELECT execution")(
      test("select all records") {
        for {
          _ <- initDb
          _ <- insertTestData
          stmt = SelectStmt(
            columns = List(
              ExprColumn(ColumnRef("id")),
              ExprColumn(ColumnRef("name")),
              ExprColumn(ColumnRef("value"))
            ),
            from = TableRef("test_entities")
          )
          results <- QueryExecutor.executeSelect(stmt, Decoder[TestEntity])
        } yield assertTrue(
          results.length == 3,
          results.map(_.name).toSet == Set("Alice", "Bob", "Charlie")
        )
      },

      test("select with where clause") {
        for {
          _ <- initDb
          _ <- insertTestData
          stmt = SelectStmt(
            columns = List(
              ExprColumn(ColumnRef("id")),
              ExprColumn(ColumnRef("name")),
              ExprColumn(ColumnRef("value"))
            ),
            from = TableRef("test_entities"),
            where = Some(BinaryOp(
              ColumnRef("value"),
              BinaryOperator.Gt,
              Literal(SqlParam(150))
            ))
          )
          results <- QueryExecutor.executeSelect(stmt, Decoder[TestEntity])
        } yield assertTrue(
          results.length == 2,
          results.map(_.name).toSet == Set("Bob", "Charlie")
        )
      },

      test("select with order by and limit") {
        for {
          _ <- initDb
          _ <- insertTestData
          stmt = SelectStmt(
            columns = List(
              ExprColumn(ColumnRef("id")),
              ExprColumn(ColumnRef("name")),
              ExprColumn(ColumnRef("value"))
            ),
            from = TableRef("test_entities"),
            orderBy = List(OrderByClause(ColumnRef("value"), SortDirection.Desc)),
            limit = Some(2)
          )
          results <- QueryExecutor.executeSelect(stmt, Decoder[TestEntity])
        } yield assertTrue(
          results.length == 2,
          results.head.name == "Charlie",
          results(1).name == "Bob"
        )
      },

      test("select with aggregates") {
        for {
          _ <- initDb
          _ <- insertTestData
          stmt = SelectStmt(
            columns = List(
              ExprColumn(Count(), Some("cnt")),
              ExprColumn(Sum(ColumnRef("value")), Some("total"))
            ),
            from = TableRef("test_entities")
          )
          // 解码为 tuple
          dec = Decoder[(Long, BigDecimal)]
          results <- QueryExecutor.executeSelect(stmt, dec)
        } yield assertTrue(
          results.length == 1,
          results.head._1 == 3L,
          results.head._2 == BigDecimal(600)
        )
      }
    ),

    suite("INSERT execution")(
      test("insert single row") {
        for {
          _ <- initDb
          stmt = InsertStmt(
            table = "test_entities",
            columns = List("name", "value"),
            values = List(List(Literal(SqlParam("David")), Literal(SqlParam(400))))
          )
          count <- QueryExecutor.executeInsert(stmt)
          results <- QueryExecutor.executeSelect(
            SelectStmt(
              columns = List(ExprColumn(ColumnRef("id")), ExprColumn(ColumnRef("name")), ExprColumn(ColumnRef("value"))),
              from = TableRef("test_entities")
            ),
            Decoder[TestEntity]
          )
        } yield assertTrue(
          count == 1L,
          results.length == 1,
          results.head.name == "David"
        )
      },

      test("insert with returning generated id") {
        for {
          _ <- initDb
          stmt = InsertStmt(
            table = "test_entities",
            columns = List("name", "value"),
            values = List(List(Literal(SqlParam("Eve")), Literal(SqlParam(500))))
          )
          generatedId <- QueryExecutor.executeInsertReturning(stmt, Decoder[Long])
        } yield assertTrue(generatedId > 0L)
      },

      test("batch insert") {
        for {
          _ <- initDb
          stmt = InsertStmt(
            table = "test_entities",
            columns = List("name", "value"),
            values = List(
              List(Literal(SqlParam("Frank")), Literal(SqlParam(600))),
              List(Literal(SqlParam("Grace")), Literal(SqlParam(700))),
              List(Literal(SqlParam("Henry")), Literal(SqlParam(800)))
            )
          )
          count <- QueryExecutor.executeInsert(stmt)
          results <- QueryExecutor.executeSelect(
            SelectStmt(
              columns = List(ExprColumn(ColumnRef("id")), ExprColumn(ColumnRef("name")), ExprColumn(ColumnRef("value"))),
              from = TableRef("test_entities")
            ),
            Decoder[TestEntity]
          )
        } yield assertTrue(
          count == 3L,
          results.length == 3
        )
      }
    ),

    suite("UPDATE execution")(
      test("update single row") {
        for {
          _ <- initDb
          _ <- insertTestData
          stmt = UpdateStmt(
            table = "test_entities",
            assignments = List(("value", Literal(SqlParam(999)))),
            where = Some(BinaryOp(ColumnRef("name"), BinaryOperator.Eq, Literal(SqlParam("Alice"))))
          )
          count <- QueryExecutor.executeUpdate(stmt)
          results <- QueryExecutor.executeSelect(
            SelectStmt(
              columns = List(ExprColumn(ColumnRef("id")), ExprColumn(ColumnRef("name")), ExprColumn(ColumnRef("value"))),
              from = TableRef("test_entities"),
              where = Some(BinaryOp(ColumnRef("name"), BinaryOperator.Eq, Literal(SqlParam("Alice"))))
            ),
            Decoder[TestEntity]
          )
        } yield assertTrue(
          count == 1L,
          results.head.value == 999
        )
      },

      test("update all rows") {
        for {
          _ <- initDb
          _ <- insertTestData
          stmt = UpdateStmt(
            table = "test_entities",
            assignments = List(("value", Literal(SqlParam(0))))
          )
          count <- QueryExecutor.executeUpdate(stmt)
          results <- QueryExecutor.executeSelect(
            SelectStmt(
              columns = List(ExprColumn(ColumnRef("id")), ExprColumn(ColumnRef("name")), ExprColumn(ColumnRef("value"))),
              from = TableRef("test_entities")
            ),
            Decoder[TestEntity]
          )
        } yield assertTrue(
          count == 3L,
          results.forall(_.value == 0)
        )
      }
    ),

    suite("DELETE execution")(
      test("delete single row") {
        for {
          _ <- initDb
          _ <- insertTestData
          stmt = DeleteStmt(
            table = "test_entities",
            where = Some(BinaryOp(ColumnRef("name"), BinaryOperator.Eq, Literal(SqlParam("Bob"))))
          )
          count <- QueryExecutor.executeDelete(stmt)
          results <- QueryExecutor.executeSelect(
            SelectStmt(
              columns = List(ExprColumn(ColumnRef("id")), ExprColumn(ColumnRef("name")), ExprColumn(ColumnRef("value"))),
              from = TableRef("test_entities")
            ),
            Decoder[TestEntity]
          )
        } yield assertTrue(
          count == 1L,
          results.length == 2,
          !results.exists(_.name == "Bob")
        )
      },

      test("delete all rows") {
        for {
          _ <- initDb
          _ <- insertTestData
          stmt = DeleteStmt(table = "test_entities")
          count <- QueryExecutor.executeDelete(stmt)
          results <- QueryExecutor.executeSelect(
            SelectStmt(
              columns = List(ExprColumn(ColumnRef("id")), ExprColumn(ColumnRef("name")), ExprColumn(ColumnRef("value"))),
              from = TableRef("test_entities")
            ),
            Decoder[TestEntity]
          )
        } yield assertTrue(
          count == 3L,
          results.isEmpty
        )
      }
    ),

    suite("Transaction")(
      test("transaction should commit on success") {
        for {
          ds <- ZIO.service[DataSource]
          _ <- Transaction.run(ds, H2Dialect) {
            initDb *>
            QueryExecutor.executeInsert(InsertStmt(
              table = "test_entities",
              columns = List("name", "value"),
              values = List(List(Literal(SqlParam("TxTest1")), Literal(SqlParam(100))))
            )) *>
            QueryExecutor.executeInsert(InsertStmt(
              table = "test_entities",
              columns = List("name", "value"),
              values = List(List(Literal(SqlParam("TxTest2")), Literal(SqlParam(200))))
            ))
          }
          // 验证提交后数据存在 - 使用已注入的 DbContext
          results <- QueryExecutor.executeSelect(
            SelectStmt(
              columns = List(ExprColumn(ColumnRef("id")), ExprColumn(ColumnRef("name")), ExprColumn(ColumnRef("value"))),
              from = TableRef("test_entities")
            ),
            Decoder[TestEntity]
          )
        } yield assertTrue(results.length == 2)
      },

      test("transaction should rollback on failure") {
        for {
          ds <- ZIO.service[DataSource]
          _ <- initDb
          // 先插入一条数据
          _ <- QueryExecutor.executeInsert(InsertStmt(
            table = "test_entities",
            columns = List("name", "value"),
            values = List(List(Literal(SqlParam("PreExisting")), Literal(SqlParam(50))))
          ))
          // 事务中插入后失败
          _ <- Transaction.run(ds, H2Dialect) {
            QueryExecutor.executeInsert(InsertStmt(
              table = "test_entities",
              columns = List("name", "value"),
              values = List(List(Literal(SqlParam("WillRollback")), Literal(SqlParam(999))))
            )) *>
            ZIO.fail(new SQLException("Intentional failure"))
          }.ignore
          // 验证回滚后只有原来的数据
          results <- QueryExecutor.executeSelect(
            SelectStmt(
              columns = List(ExprColumn(ColumnRef("id")), ExprColumn(ColumnRef("name")), ExprColumn(ColumnRef("value"))),
              from = TableRef("test_entities")
            ),
            Decoder[TestEntity]
          )
        } yield assertTrue(
          results.length == 1,
          results.head.name == "PreExisting"
        )
      }
    )
  ).provide(dataSourceLayer, dbContextLayer) @@ sequential
}
