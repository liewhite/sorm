package sorm.action

import sorm.ast.*
import sorm.dialect.Dialect

/** DeleteAction - represents a DELETE operation
  *
  * Stores DeleteStmt AST instead of jOOQ builder.
  */
final class DeleteAction[T](
  private[sorm] val _stmt: DeleteStmt,
  val dialect: Dialect
) {

  /** Get the underlying DeleteStmt AST */
  def stmt: DeleteStmt = _stmt

  /** Get SQL string */
  def sql: String = dialect.renderDelete(_stmt).sql

  /** Get SQL with inlined parameters */
  def sqlWithParams: String = dialect.renderDelete(_stmt).inlinedSQL

  // ========== Internal Accessors ==========

  private[sorm] def getStmt: DeleteStmt = _stmt
}

object DeleteAction {
  def apply[T](stmt: DeleteStmt, dialect: Dialect): DeleteAction[T] = new DeleteAction[T](stmt, dialect)
}
