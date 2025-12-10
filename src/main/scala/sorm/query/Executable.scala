package sorm.query

import sorm.ast.SelectStmt
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.DialectType
import sorm.dialect.{Dialect, DialectType}
import zio.*
import java.sql.SQLException

/** Executable trait - base for all query types that can return results */
trait Executable[T] {

  /** Get the underlying SelectStmt AST */
  def stmt: SelectStmt

  /** Get the Decoder */
  def decoder: Decoder[T]

  /** Get SQL string (requires dialect from context) */
  def sql(using dialect: Dialect): String = dialect.render(stmt).sql

  /** Get SQL with inlined parameters (requires dialect from context) */
  def sqlWithParams(using dialect: Dialect): String = dialect.render(stmt).inlinedSQL

  /** Execute query and return all results */
  def execute: ZIO[DbContext[DialectType], SQLException, List[T]] =
    QueryExecutor.executeSelect(stmt, decoder)

  /** Execute query and return single result (fail if not exactly one) */
  def executeSingle: ZIO[DbContext[DialectType], SQLException, T] =
    execute.flatMap {
      case head :: Nil => ZIO.succeed(head)
      case Nil         => ZIO.fail(new SQLException("Expected single result but got none"))
      case results     => ZIO.fail(new SQLException(s"Expected single result but got ${results.size}"))
    }

  /** Execute query and return Option */
  def executeOption: ZIO[DbContext[DialectType], SQLException, Option[T]] =
    execute.map(_.headOption)
}
