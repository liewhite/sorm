package sorm.action

import sorm.ast.*
import sorm.connection.DbContext
import sorm.dialect.DialectType
import sorm.dialect.Dialect
import sorm.query.QueryExecutor
import zio.*
import java.sql.SQLException

/** UpdateAction - represents an UPDATE operation
  *
  * Stores UpdateStmt AST instead of jOOQ builder.
  */
final class UpdateAction[T](
  private[sorm] val _stmt: UpdateStmt
) {

  /** Get the underlying UpdateStmt AST */
  def stmt: UpdateStmt = _stmt

  /** Get SQL string (requires dialect from context) */
  def sql(using dialect: Dialect): String = dialect.renderUpdate(_stmt).sql

  /** Get SQL with inlined parameters (requires dialect from context) */
  def sqlWithParams(using dialect: Dialect): String = dialect.renderUpdate(_stmt).inlinedSQL

  /** Execute update and return affected row count */
  def execute: ZIO[DbContext[DialectType], SQLException, Long] = QueryExecutor.executeUpdate(_stmt)

  // ========== Internal Accessors ==========

  private[sorm] def getStmt: UpdateStmt = _stmt
}

object UpdateAction {
  def apply[T](stmt: UpdateStmt): UpdateAction[T] = new UpdateAction[T](stmt)
}
