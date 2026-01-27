package sorm.action

import sorm.ast.*
import sorm.dialect.Dialect
import sorm.UpdateOp

/** UpdateAction - represents an UPDATE operation
  *
  * Stores UpdateStmt AST instead of jOOQ builder.
  */
final class UpdateAction[T](
  private[sorm] val _stmt: UpdateStmt,
  val dialect: Dialect
) extends UpdateOp {

  /** Get the underlying UpdateStmt AST */
  def stmt: UpdateStmt = _stmt

  /** Get SQL string */
  def sql: String = dialect.renderUpdate(_stmt).sql

  /** Get SQL with inlined parameters */
  def sqlWithParams: String = dialect.renderUpdate(_stmt).inlinedSQL

  // ========== Internal Accessors ==========

  private[sorm] def getStmt: UpdateStmt = _stmt
}

object UpdateAction {
  def apply[T](stmt: UpdateStmt, dialect: Dialect): UpdateAction[T] = new UpdateAction[T](stmt, dialect)
}
