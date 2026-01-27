package sorm

import sorm.ast.{SelectStmt, InsertStmt, UpdateStmt, DeleteStmt}
import sorm.codec.Decoder

/** Marker traits for grouping query/action types by execution pattern.
  *
  * These traits allow Execute type class to provide unified implementation
  * for each category instead of individual types.
  *
  * Categories:
  * - SelectOp: SELECT queries returning List[T]
  * - AggregateOp: Aggregate queries returning single value R
  * - GroupedAggregateOp: Grouped aggregate queries returning List[R]
  * - InsertOp: INSERT returning affected rows (Long)
  * - UpdateOp: UPDATE returning affected rows (Long)
  * - DeleteOp: DELETE returning affected rows (Long)
  * - InsertReturningOp: INSERT RETURNING generated value R
  */

/** SELECT operations returning List[T] */
trait SelectOp[T] {
  def stmt: SelectStmt
  def decoder: Decoder[T]
}

/** Non-grouped aggregate operations returning single value R */
trait AggregateOp[R] {
  def stmt: SelectStmt
  def _decoder: Decoder[R]
}

/** Grouped aggregate operations returning List[R] */
trait GroupedAggregateOp[R] {
  def stmt: SelectStmt
  def _decoder: Decoder[R]
}

/** INSERT operations returning affected row count */
trait InsertOp {
  def stmt: InsertStmt
  def getIsNoOp: Boolean
}

/** UPDATE operations returning affected row count */
trait UpdateOp {
  def stmt: UpdateStmt
}

/** DELETE operations returning affected row count */
trait DeleteOp {
  def stmt: DeleteStmt
}

/** INSERT RETURNING operations returning generated value */
trait InsertReturningOp[R] {
  def stmt: InsertStmt
  def getDecoder: Decoder[R]
}
