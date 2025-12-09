package sorm.connection

import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import zio.*
import javax.sql.DataSource

/** HikariCP 连接池配置 */
case class PoolConfig(
  jdbcUrl: String,
  username: String = "",
  password: String = "",
  maxPoolSize: Int = 10,
  minIdle: Int = 2,
  connectionTimeout: Long = 30000,
  idleTimeout: Long = 600000,
  maxLifetime: Long = 1800000,
  poolName: String = "sorm-pool"
)

object PoolConfig {
  /** 从 JDBC URL 创建简单配置 */
  def simple(jdbcUrl: String): PoolConfig = PoolConfig(jdbcUrl = jdbcUrl)

  /** H2 内存数据库配置 */
  def h2InMemory(dbName: String = "test"): PoolConfig =
    PoolConfig(
      jdbcUrl = s"jdbc:h2:mem:$dbName;DB_CLOSE_DELAY=-1",
      username = "sa",
      password = ""
    )

  /** PostgreSQL 配置 */
  def postgres(host: String, port: Int, database: String, username: String, password: String): PoolConfig =
    PoolConfig(
      jdbcUrl = s"jdbc:postgresql://$host:$port/$database",
      username = username,
      password = password
    )

  /** MySQL 配置 */
  def mysql(host: String, port: Int, database: String, username: String, password: String): PoolConfig =
    PoolConfig(
      jdbcUrl = s"jdbc:mysql://$host:$port/$database",
      username = username,
      password = password
    )
}

/** HikariCP 连接池管理 */
object ConnectionPool {

  /** 创建 HikariDataSource (带资源管理) */
  def make(config: PoolConfig): ZIO[Scope, Throwable, HikariDataSource] =
    ZIO.acquireRelease(
      ZIO.attempt {
        val hc = new HikariConfig()
        hc.setJdbcUrl(config.jdbcUrl)
        if config.username.nonEmpty then hc.setUsername(config.username)
        if config.password.nonEmpty then hc.setPassword(config.password)
        hc.setMaximumPoolSize(config.maxPoolSize)
        hc.setMinimumIdle(config.minIdle)
        hc.setConnectionTimeout(config.connectionTimeout)
        hc.setIdleTimeout(config.idleTimeout)
        hc.setMaxLifetime(config.maxLifetime)
        hc.setPoolName(config.poolName)
        new HikariDataSource(hc)
      }
    )(ds => ZIO.succeed(ds.close()))

  /** 创建 DataSource Layer */
  def layer(config: PoolConfig): ZLayer[Any, Throwable, DataSource] =
    ZLayer.scoped(make(config))

  /** 从现有 DataSource 创建 Layer (不管理生命周期) */
  def fromDataSource(ds: DataSource): ZLayer[Any, Nothing, DataSource] =
    ZLayer.succeed(ds)
}
