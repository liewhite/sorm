package sorm.action

import sorm.ast.*
import sorm.connection.DbContext
import sorm.dialect.Dialect
import sorm.query.QueryExecutor
import zio.*
import java.sql.SQLException

/** UpdateAction - represents an UPDATE operation
  *
  * Stores UpdateStmt AST instead of jOOQ builder.
  */
final class UpdateAction[T](
  private[sorm] val _stmt: UpdateStmt,
  val dialect: Dialect
) {

  /** Get the underlying UpdateStmt AST */
  def stmt: UpdateStmt = _stmt

  /** Get SQL string */
  def sql: String = dialect.renderUpdate(_stmt).sql

  /** Get SQL with inlined parameters */
  def sqlWithParams: String = dialect.renderUpdate(_stmt).inlinedSQL

  /** Execute update and return affected row count */
  def execute: ZIO[DbContext[Dialect], SQLException, Long] = QueryExecutor.executeUpdate(_stmt)

  // ========== Internal Accessors ==========

  private[sorm] def getStmt: UpdateStmt = _stmt
}

object UpdateAction {
  def apply[T](stmt: UpdateStmt, dialect: Dialect): UpdateAction[T] = new UpdateAction[T](stmt, dialect)
}
