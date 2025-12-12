package sorm.query

import sorm.ast.SqlParam
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import zio.*
import java.sql.SQLException

/** Raw SQL query - allows executing arbitrary SQL with type-safe result decoding
  *
  * Example:
  * {{{
  * Query.raw[User]("SELECT * FROM users WHERE age > ?", List(SqlParam.IntP(18))).execute
  * Query.raw[(String, Int)]("SELECT name, age FROM users").execute
  * }}}
  */
class RawQuery[T](
  private val sql: String,
  private val params: List[SqlParam],
  private val _decoder: Decoder[T]
) {

  /** Get the raw SQL string */
  def sqlString: String = sql

  /** Get parameters */
  def parameters: List[SqlParam] = params

  /** Execute raw SQL query and return results */
  def execute: ZIO[DbContext[Dialect], SQLException, List[T]] =
    ZIO.serviceWithZIO[DbContext[Dialect]] { ctx =>
      ctx.withConnection { conn =>
        val stmt = conn.prepareStatement(sql)
        try {
          // Set parameters using QueryExecutor's parameter setter
          QueryExecutor.setParameters(stmt, params)

          // Execute query
          val rs = stmt.executeQuery()
          try {
            val buffer = scala.collection.mutable.ListBuffer[T]()
            while (rs.next()) {
              buffer += _decoder.decode(rs, 0)
            }
            buffer.toList
          } finally {
            rs.close()
          }
        } finally {
          stmt.close()
        }
      }
    }

  /** Execute query and return single result (fail if not exactly one) */
  def executeSingle: ZIO[DbContext[Dialect], SQLException, T] =
    execute.flatMap {
      case head :: Nil => ZIO.succeed(head)
      case Nil         => ZIO.fail(new SQLException("Expected single result but got none"))
      case results     => ZIO.fail(new SQLException(s"Expected single result but got ${results.size}"))
    }

  /** Execute query and return Option */
  def executeOption: ZIO[DbContext[Dialect], SQLException, Option[T]] =
    execute.map(_.headOption)
}

object RawQuery {
  def apply[T: Decoder](sql: String, params: List[SqlParam] = Nil): RawQuery[T] =
    new RawQuery(sql, params, summon[Decoder[T]])
}
