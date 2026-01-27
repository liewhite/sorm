package sorm.query.dsl

import sorm.ast.SqlParam
import sorm.codec.Decoder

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

  /** Get the Decoder */
  def decoder: Decoder[T] = _decoder
}

object RawQuery {
  def apply[T: Decoder](sql: String, params: List[SqlParam] = Nil): RawQuery[T] =
    new RawQuery(sql, params, summon[Decoder[T]])
}
