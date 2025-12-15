package sorm.unit

import zio.*
import zio.test.*
import zio.test.Assertion.*
import sorm.connection.{PoolConfig, ConnectionPool, DbContext}
import sorm.dialect.H2Dialect
import javax.sql.DataSource
import org.h2.jdbcx.JdbcDataSource

/**
 * 单元测试: 连接配置
 *
 * 测试维度: PoolConfig 配置生成
 * 无需数据库连接，纯函数测试
 */
object ConnectionConfigSpec extends ZIOSpecDefault {

  override def spec = suite("ConnectionConfigSpec")(
    suite("PoolConfig")(
      test("simple creates config with URL only") {
        val config = PoolConfig.simple("jdbc:h2:mem:test")
        assertTrue(
          config.jdbcUrl == "jdbc:h2:mem:test",
          config.username == "",
          config.password == "",
          config.maxPoolSize == 10,
          config.minIdle == 2
        )
      },

      test("h2InMemory generates correct URL with default name") {
        val config = PoolConfig.h2InMemory()
        assertTrue(
          config.jdbcUrl == "jdbc:h2:mem:test;DB_CLOSE_DELAY=-1",
          config.username == "sa",
          config.password == ""
        )
      },

      test("h2InMemory generates correct URL with custom name") {
        val config = PoolConfig.h2InMemory("mydb")
        assertTrue(
          config.jdbcUrl == "jdbc:h2:mem:mydb;DB_CLOSE_DELAY=-1"
        )
      },

      test("postgres generates correct URL") {
        val config = PoolConfig.postgres("localhost", 5432, "mydb", "user", "pass")
        assertTrue(
          config.jdbcUrl == "jdbc:postgresql://localhost:5432/mydb",
          config.username == "user",
          config.password == "pass"
        )
      },

      test("mysql generates correct URL") {
        val config = PoolConfig.mysql("127.0.0.1", 3306, "testdb", "root", "secret")
        assertTrue(
          config.jdbcUrl == "jdbc:mysql://127.0.0.1:3306/testdb",
          config.username == "root",
          config.password == "secret"
        )
      },

      test("custom pool settings are preserved") {
        val config = PoolConfig(
          jdbcUrl = "jdbc:h2:mem:custom",
          username = "user",
          password = "pass",
          maxPoolSize = 20,
          minIdle = 5,
          connectionTimeout = 60000,
          idleTimeout = 300000,
          maxLifetime = 900000,
          poolName = "custom-pool"
        )
        assertTrue(
          config.maxPoolSize == 20,
          config.minIdle == 5,
          config.connectionTimeout == 60000,
          config.idleTimeout == 300000,
          config.maxLifetime == 900000,
          config.poolName == "custom-pool"
        )
      }
    ),

    suite("ConnectionPool")(
      test("make creates HikariDataSource and closes on release") {
        val config = PoolConfig.h2InMemory("pool_test")
        for {
          result <- ZIO.scoped {
            for {
              ds <- ConnectionPool.make(config)
              isOpen <- ZIO.attempt(!ds.isClosed)
            } yield isOpen
          }
        } yield assertTrue(result)
      },

      test("layer provides DataSource") {
        val config = PoolConfig.h2InMemory("layer_test")
        for {
          result <- ZIO.serviceWith[DataSource](_.isInstanceOf[DataSource])
                       .provideLayer(ConnectionPool.layer(config))
        } yield assertTrue(result)
      },

      test("fromDataSource wraps existing DataSource") {
        val ds = new JdbcDataSource()
        ds.setURL("jdbc:h2:mem:wrap_test")
        for {
          result <- ZIO.serviceWith[DataSource](_ eq ds)
                       .provideLayer(ConnectionPool.fromDataSource(ds))
        } yield assertTrue(result)
      }
    ),

    suite("DbContext")(
      test("apply creates context from DataSource") {
        val ds = new JdbcDataSource()
        ds.setURL("jdbc:h2:mem:ctx_test;DB_CLOSE_DELAY=-1")
        ds.setUser("sa")
        val ctx = DbContext(ds, H2Dialect)
        assertTrue(ctx.dialect == H2Dialect)
      },

      test("forH2 creates H2 context") {
        val ds = new JdbcDataSource()
        ds.setURL("jdbc:h2:mem:for_h2_test;DB_CLOSE_DELAY=-1")
        ds.setUser("sa")
        val ctx = DbContext.forH2(ds)
        assertTrue(ctx.dialect == H2Dialect)
      },

      test("layerH2 exists and can be composed") {
        // 验证 layerH2 可以正确创建
        val layer = DbContext.layerH2
        assertTrue(layer != null)
      },

      test("withConnection executes operation with connection") {
        val ds = new JdbcDataSource()
        ds.setURL("jdbc:h2:mem:with_conn_test;DB_CLOSE_DELAY=-1")
        ds.setUser("sa")
        val ctx = DbContext(ds, H2Dialect)
        for {
          result <- ctx.withConnection { conn =>
            !conn.isClosed
          }
        } yield assertTrue(result)
      }
    )
  )
}
