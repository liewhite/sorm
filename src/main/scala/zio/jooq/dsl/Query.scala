package zio.jooq.dsl

import org.jooq.SQLDialect
import zio.jooq.wrapper.JooqQuery
import zio.jooq.`macro`.QueryMacro

/** Query Builder - carries dialect configuration, serves as query entry point */
class Query(val dialect: SQLDialect) {

  /** Query entry point - expands to JooqQuery[T] at compile time */
  inline def apply[T <: Product]: JooqQuery[T] = ${ QueryMacro.queryImpl[T]('this) }
}

object Query {

  def apply(dialect: SQLDialect): Query = new Query(dialect)

  // Predefined common dialects
  val postgres: Query = Query(SQLDialect.POSTGRES)
  val mysql: Query = Query(SQLDialect.MYSQL)
  val h2: Query = Query(SQLDialect.H2)
  val sqlite: Query = Query(SQLDialect.SQLITE)
  val default: Query = Query(SQLDialect.DEFAULT)
}
