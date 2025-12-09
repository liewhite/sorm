package sorm.query

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import zio.*
import java.sql.SQLException

/** GroupedAggregateQuery - result of grouped aggregate operations
  *
  * Returns a list of (key, value) pairs when executed.
  *
  * Example:
  * {{{
  * query[User].groupBy(_.department).count.execute  // ZIO[DbContext, SQLException, List[(String, Long)]]
  * query[User].groupBy(_.department).count.sql      // "SELECT department, COUNT(*) FROM users GROUP BY department"
  * }}}
  */
final class GroupedAggregateQuery[R](
  private[sorm] val _stmt: SelectStmt,
  private[sorm] val _decoder: Decoder[R]
) {

  /** Get the underlying SelectStmt AST */
  def stmt: SelectStmt = _stmt

  /** Get SQL string (requires dialect from context) */
  def sql(using dialect: Dialect): String = dialect.render(_stmt).sql

  /** Get SQL with inlined parameters (requires dialect from context) */
  def sqlWithParams(using dialect: Dialect): String = dialect.render(_stmt).inlinedSQL

  /** Execute and return the list of grouped aggregate values */
  def execute: ZIO[DbContext, SQLException, List[R]] =
    ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val rendered = ctx.dialect.render(_stmt)
        val ps = conn.prepareStatement(rendered.sql)
        try {
          QueryExecutor.setParameters(ps, rendered.params)
          val rs = ps.executeQuery()
          try {
            val buffer = collection.mutable.ListBuffer[R]()
            while rs.next() do
              buffer += _decoder.decode(rs, 0)
            buffer.toList
          } finally rs.close()
        } finally ps.close()
      }
    }
}

object GroupedAggregateQuery {
  def apply[R](
    stmt: SelectStmt,
    decoder: Decoder[R]
  ): GroupedAggregateQuery[R] = new GroupedAggregateQuery(stmt, decoder)
}
