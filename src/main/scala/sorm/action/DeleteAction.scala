package sorm.action

import sorm.ast.*
import sorm.connection.DbContext
import sorm.dialect.DialectType
import sorm.dialect.Dialect
import sorm.query.QueryExecutor
import zio.*
import java.sql.SQLException

/** DeleteAction - represents a DELETE operation
  *
  * Stores DeleteStmt AST instead of jOOQ builder.
  */
final class DeleteAction[T](
  private[sorm] val _stmt: DeleteStmt
) {

  /** Get the underlying DeleteStmt AST */
  def stmt: DeleteStmt = _stmt

  /** Get SQL string (requires dialect from context) */
  def sql(using dialect: Dialect): String = dialect.renderDelete(_stmt).sql

  /** Get SQL with inlined parameters (requires dialect from context) */
  def sqlWithParams(using dialect: Dialect): String = dialect.renderDelete(_stmt).inlinedSQL

  /** Execute delete and return affected row count */
  def execute: ZIO[DbContext[DialectType], SQLException, Long] = QueryExecutor.executeDelete(_stmt)

  // ========== Internal Accessors ==========

  private[sorm] def getStmt: DeleteStmt = _stmt
}

object DeleteAction {
  def apply[T](stmt: DeleteStmt): DeleteAction[T] = new DeleteAction[T](stmt)
}
