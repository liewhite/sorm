package sorm.action

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import sorm.query.QueryExecutor
import sorm.`macro`.QueryStepMacro
import zio.*
import java.sql.SQLException

/** InsertAction - represents an INSERT operation
  *
  * Stores InsertStmt AST instead of jOOQ builder.
  * Type parameter D tracks dialect type for compile-time method availability.
  */
final class InsertAction[T <: Product, D <: Dialect](
  private[sorm] val _stmt: InsertStmt,
  val dialect: Dialect,
  private[sorm] val isNoOp: Boolean = false
) {

  /** Get the underlying InsertStmt AST */
  def stmt: InsertStmt = _stmt

  /** Get SQL string */
  def sql: String =
    if isNoOp then "-- no-op (empty batch)"
    else dialect.renderInsert(_stmt).sql

  /** Get SQL with inlined parameters */
  def sqlWithParams: String =
    if isNoOp then "-- no-op (empty batch)"
    else dialect.renderInsert(_stmt).inlinedSQL

  /** Execute insert and return affected row count */
  def execute: ZIO[DbContext[Dialect], SQLException, Long] =
    if isNoOp then ZIO.succeed(0L)
    else QueryExecutor.executeInsert(_stmt)

  /** Get returning columns */
  def getReturningColumns: Option[List[String]] = _stmt.returning

  // ========== Internal Accessors ==========

  private[sorm] def getStmt: InsertStmt = _stmt
  private[sorm] def getIsNoOp: Boolean = isNoOp
}

object InsertAction {
  def apply[T <: Product, D <: Dialect](stmt: InsertStmt, dialect: Dialect): InsertAction[T, D] =
    new InsertAction[T, D](stmt, dialect)

  def noOp[T <: Product, D <: Dialect](tableName: String, dialect: Dialect): InsertAction[T, D] =
    new InsertAction[T, D](InsertStmt(tableName, Nil, Nil), dialect, isNoOp = true)
}

/** InsertActionWithConflict - represents an INSERT with ON CONFLICT clause
  *
  * This is an intermediate state before DO UPDATE/DO NOTHING is specified.
  * Type parameter D tracks dialect type for compile-time method availability.
  */
final class InsertActionWithConflict[T <: Product, D <: Dialect](
  private[sorm] val _stmt: InsertStmt,
  private[sorm] val _conflictColumns: List[String],
  val dialect: Dialect
) {

  /** Specify update assignments for DO UPDATE SET */
  inline def doUpdate(inline updateExpr: T => T): InsertAction[T, D] =
    ${ QueryStepMacro.doUpdateImpl[T, D]('{ this }, 'updateExpr) }

  /** Do nothing on conflict (ignore the insert) */
  inline def doNothing: InsertAction[T, D] =
    ${ QueryStepMacro.doNothingImpl[T, D]('{ this }) }

  // ========== Internal Accessors ==========

  private[sorm] def getStmt: InsertStmt = _stmt
  private[sorm] def getConflictColumns: List[String] = _conflictColumns
}

object InsertActionWithConflict {
  def apply[T <: Product, D <: Dialect](stmt: InsertStmt, conflictColumns: List[String], dialect: Dialect): InsertActionWithConflict[T, D] =
    new InsertActionWithConflict[T, D](stmt, conflictColumns, dialect)
}
