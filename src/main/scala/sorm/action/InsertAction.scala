package sorm.action

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.DialectType
import sorm.dialect.Dialect
import sorm.query.QueryExecutor
import sorm.`macro`.QueryStepMacro
import zio.*
import java.sql.SQLException

/** InsertAction - represents an INSERT operation
  *
  * Stores InsertStmt AST instead of jOOQ builder.
  */
final class InsertAction[T <: Product](
  private[sorm] val _stmt: InsertStmt,
  private[sorm] val isNoOp: Boolean = false
) {

  /** Get the underlying InsertStmt AST */
  def stmt: InsertStmt = _stmt

  /** Get SQL string (requires dialect from context) */
  def sql(using dialect: Dialect): String =
    if isNoOp then "-- no-op (empty batch)"
    else dialect.renderInsert(_stmt).sql

  /** Get SQL with inlined parameters (requires dialect from context) */
  def sqlWithParams(using dialect: Dialect): String =
    if isNoOp then "-- no-op (empty batch)"
    else dialect.renderInsert(_stmt).inlinedSQL

  /** Execute insert and return affected row count */
  def execute: ZIO[DbContext[DialectType], SQLException, Long] =
    if isNoOp then ZIO.succeed(0L)
    else QueryExecutor.executeInsert(_stmt)

  /** Return generated key field */
  inline def returningGenerated[R](inline f: T => R): InsertReturning[R] =
    ${ QueryStepMacro.returningImpl[T, R]('{ this }, 'f) }

  /** Specify conflict columns for UPSERT (ON CONFLICT) - PostgreSQL/SQLite */
  inline def onConflict(inline conflictSelector: T => Any): InsertActionWithConflict[T] =
    ${ QueryStepMacro.onConflictImpl[T]('{ this }, 'conflictSelector) }

  /** MySQL-specific: ON DUPLICATE KEY UPDATE */
  inline def onDuplicateKeyUpdate(inline updateExpr: T => T): InsertAction[T] =
    ${ QueryStepMacro.onDuplicateKeyUpdateImpl[T]('{ this }, 'updateExpr) }

  /** Get returning columns */
  def getReturningColumns: Option[List[String]] = _stmt.returning

  // ========== Internal Accessors ==========

  private[sorm] def getStmt: InsertStmt = _stmt
  private[sorm] def getIsNoOp: Boolean = isNoOp
}

object InsertAction {
  def apply[T <: Product](stmt: InsertStmt): InsertAction[T] =
    new InsertAction[T](stmt)

  def noOp[T <: Product](tableName: String): InsertAction[T] =
    new InsertAction[T](InsertStmt(tableName, Nil, Nil), isNoOp = true)
}

/** InsertActionWithConflict - represents an INSERT with ON CONFLICT clause
  *
  * This is an intermediate state before DO UPDATE/DO NOTHING is specified.
  */
final class InsertActionWithConflict[T <: Product](
  private[sorm] val _stmt: InsertStmt,
  private[sorm] val _conflictColumns: List[String]
) {

  /** Specify update assignments for DO UPDATE SET */
  inline def doUpdate(inline updateExpr: T => T): InsertAction[T] =
    ${ QueryStepMacro.doUpdateImpl[T]('{ this }, 'updateExpr) }

  /** Do nothing on conflict (ignore the insert) */
  inline def doNothing: InsertAction[T] =
    ${ QueryStepMacro.doNothingImpl[T]('{ this }) }

  // ========== Internal Accessors ==========

  private[sorm] def getStmt: InsertStmt = _stmt
  private[sorm] def getConflictColumns: List[String] = _conflictColumns
}

object InsertActionWithConflict {
  def apply[T <: Product](stmt: InsertStmt, conflictColumns: List[String]): InsertActionWithConflict[T] =
    new InsertActionWithConflict[T](stmt, conflictColumns)
}
