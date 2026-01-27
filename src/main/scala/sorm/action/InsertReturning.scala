package sorm.action

import sorm.ast.*
import sorm.codec.Decoder
import sorm.dialect.Dialect

/** InsertReturning - represents an INSERT with RETURNING clause
  *
  * Returns the generated key(s) after insert.
  */
final class InsertReturning[R](
  private[sorm] val _stmt: InsertStmt,
  private[sorm] val _decoder: Decoder[R],
  val dialect: Dialect
) {

  /** Get the underlying InsertStmt AST */
  def stmt: InsertStmt = _stmt

  /** Get SQL string */
  def sql: String = dialect.renderInsert(_stmt).sql

  /** Get SQL with inlined parameters */
  def sqlWithParams: String = dialect.renderInsert(_stmt).inlinedSQL

  // ========== Internal Accessors ==========

  private[sorm] def getStmt: InsertStmt = _stmt
  private[sorm] def getDecoder: Decoder[R] = _decoder
}

object InsertReturning {
  def apply[R](stmt: InsertStmt, decoder: Decoder[R], dialect: Dialect): InsertReturning[R] =
    new InsertReturning(stmt, decoder, dialect)
}
