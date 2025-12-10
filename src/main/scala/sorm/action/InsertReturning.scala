package sorm.action

import sorm.ast.*
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.DialectType
import sorm.dialect.Dialect
import sorm.query.QueryExecutor
import zio.*
import java.sql.SQLException

/** InsertReturning - represents an INSERT with RETURNING clause
  *
  * Returns the generated key(s) after insert.
  */
final class InsertReturning[R](
  private[sorm] val _stmt: InsertStmt,
  private[sorm] val _decoder: Decoder[R]
) {

  /** Get the underlying InsertStmt AST */
  def stmt: InsertStmt = _stmt

  /** Get SQL string (requires dialect from context) */
  def sql(using dialect: Dialect): String = dialect.renderInsert(_stmt).sql

  /** Get SQL with inlined parameters (requires dialect from context) */
  def sqlWithParams(using dialect: Dialect): String = dialect.renderInsert(_stmt).inlinedSQL

  /** Execute insert and return the generated value */
  def execute: ZIO[DbContext[DialectType], SQLException, R] =
    QueryExecutor.executeInsertReturning(_stmt, _decoder)

  /** Execute insert and return the generated value as Option */
  def executeOption: ZIO[DbContext[DialectType], SQLException, Option[R]] =
    QueryExecutor.executeInsertReturningOption(_stmt, _decoder)

  // ========== Internal Accessors ==========

  private[sorm] def getStmt: InsertStmt = _stmt
  private[sorm] def getDecoder: Decoder[R] = _decoder
}

object InsertReturning {
  def apply[R](stmt: InsertStmt, decoder: Decoder[R]): InsertReturning[R] =
    new InsertReturning(stmt, decoder)
}
