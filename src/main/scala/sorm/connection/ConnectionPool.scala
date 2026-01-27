package sorm.connection

import io.agroal.api.AgroalDataSource
import io.agroal.api.configuration.supplier.{
  AgroalDataSourceConfigurationSupplier,
  AgroalConnectionPoolConfigurationSupplier,
  AgroalConnectionFactoryConfigurationSupplier
}
import io.agroal.api.security.{NamePrincipal, SimplePassword}
import java.time.Duration

/** Agroal 连接池配置 */
case class PoolConfig(
  jdbcUrl: String,
  username: String = "",
  password: String = "",
  maxSize: Int = 10,
  minSize: Int = 2,
  acquisitionTimeout: Duration = Duration.ofSeconds(30),
  idleTimeout: Duration = Duration.ofMinutes(10),
  maxLifetime: Duration = Duration.ofMinutes(30)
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

/** Agroal 连接池管理 */
object ConnectionPool {

  /** 创建 AgroalDataSource */
  def create(config: PoolConfig): AgroalDataSource = {
    val configSupplier = new AgroalDataSourceConfigurationSupplier()
      .connectionPoolConfiguration { cp =>
        cp.minSize(config.minSize)
          .maxSize(config.maxSize)
          .acquisitionTimeout(config.acquisitionTimeout)
          .maxLifetime(config.maxLifetime)
          .connectionFactoryConfiguration { cf =>
            cf.jdbcUrl(config.jdbcUrl)
              .autoCommit(true)
            // Set credentials if provided
            if (config.username.nonEmpty) {
              cf.principal(new NamePrincipal(config.username))
            }
            if (config.password.nonEmpty) {
              cf.credential(new SimplePassword(config.password))
            }
            cf
          }
      }

    AgroalDataSource.from(configSupplier)
  }
}
