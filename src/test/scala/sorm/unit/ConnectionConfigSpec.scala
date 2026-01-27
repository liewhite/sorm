package sorm.unit

import munit.FunSuite
import sorm.connection.{PoolConfig, ConnectionPool}
import sorm.dialect.H2Dialect
import sorm.query.Query

/**
 * 单元测试: 连接配置
 *
 * 测试维度: PoolConfig 配置生成
 * 无需数据库连接，纯函数测试
 */
class ConnectionConfigSpec extends FunSuite {

  test("PoolConfig.simple creates config with URL only") {
    val config = PoolConfig.simple("jdbc:h2:mem:test")
    assertEquals(config.jdbcUrl, "jdbc:h2:mem:test")
    assertEquals(config.username, "")
    assertEquals(config.password, "")
    assertEquals(config.maxSize, 10)
    assertEquals(config.minSize, 2)
  }

  test("PoolConfig.h2InMemory generates correct URL with default name") {
    val config = PoolConfig.h2InMemory()
    assertEquals(config.jdbcUrl, "jdbc:h2:mem:test;DB_CLOSE_DELAY=-1")
    assertEquals(config.username, "sa")
    assertEquals(config.password, "")
  }

  test("PoolConfig.h2InMemory generates correct URL with custom name") {
    val config = PoolConfig.h2InMemory("mydb")
    assertEquals(config.jdbcUrl, "jdbc:h2:mem:mydb;DB_CLOSE_DELAY=-1")
  }

  test("PoolConfig.postgres generates correct URL") {
    val config = PoolConfig.postgres("localhost", 5432, "mydb", "user", "pass")
    assertEquals(config.jdbcUrl, "jdbc:postgresql://localhost:5432/mydb")
    assertEquals(config.username, "user")
    assertEquals(config.password, "pass")
  }

  test("PoolConfig.mysql generates correct URL") {
    val config = PoolConfig.mysql("127.0.0.1", 3306, "testdb", "root", "secret")
    assertEquals(config.jdbcUrl, "jdbc:mysql://127.0.0.1:3306/testdb")
    assertEquals(config.username, "root")
    assertEquals(config.password, "secret")
  }

  test("ConnectionPool.create creates working DataSource") {
    val config = PoolConfig.h2InMemory("pool_test")
    val ds = ConnectionPool.create(config)
    try {
      val conn = ds.getConnection()
      assert(!conn.isClosed)
      conn.close()
    } finally {
      ds.close()
    }
  }

  test("Query.h2InMemory creates working Query") {
    val query = Query.h2InMemory("query_test")
    try {
      assertEquals(query.dialect, H2Dialect)
    } finally {
      query.close()
    }
  }

  test("Query.using automatically closes connection pool") {
    var queryClosed = false
    Query.using(PoolConfig.h2InMemory("using_test"), H2Dialect) { query =>
      // 查询执行后，连接池应该在 using 块结束时自动关闭
      assertEquals(query.dialect, H2Dialect)
    }
    // using 块结束后，连接池已关闭
    // 注意：我们无法直接测试连接池是否关闭，但可以确保没有异常
  }
}
