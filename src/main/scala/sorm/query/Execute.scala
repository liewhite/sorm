package sorm.query

import sorm.action.*
import sorm.ast.SelectStmt
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import sorm.query.dsl.RawQuery
import sorm.query.executor.QueryExecutor
import sorm.{SelectOp, AggregateOp, GroupedAggregateOp, InsertOp, UpdateOp, DeleteOp, InsertReturningOp}
import zio.*
import java.sql.SQLException

/** Execute type class - unified execution interface for all query/action types
  *
  * Uses marker traits (SelectOp, AggregateOp, etc.) to group similar types,
  * reducing given instances from 14 to 8.
  *
  * Example:
  * {{{
  * // SELECT - List[User]
  * query[User].filter(_.age > 18).execute
  *
  * // Aggregate - Long
  * query[User].count.execute
  *
  * // INSERT - Long
  * query[User].insert(user).execute
  *
  * // UPDATE - Long
  * query[User].filter(_.id == 1L).update(_.copy(name = "x")).execute
  * }}}
  */
trait Execute[Op] {
  type Result
  def run(op: Op): ZIO[DbContext[Dialect], SQLException, Result]
}

object Execute {
  type Aux[Op, R] = Execute[Op] { type Result = R }

  // ========== SELECT Operations (7 types unified) ==========
  // TableQuery, FilteredQuery, MappedQuery, SortedQuery, LimitedQuery, DistinctQuery, JoinedQuery

  given selectOpExecute[Op <: SelectOp[T], T]: Aux[Op, List[T]] = new Execute[Op] {
    type Result = List[T]
    def run(op: Op): ZIO[DbContext[Dialect], SQLException, List[T]] =
      QueryExecutor.executeSelect(op.stmt, op.decoder)
  }

  // ========== AggregateOp (1 type) ==========
  // AggregateQuery

  given aggregateOpExecute[Op <: AggregateOp[R], R]: Aux[Op, R] = new Execute[Op] {
    type Result = R
    def run(op: Op): ZIO[DbContext[Dialect], SQLException, R] =
      QueryExecutor.executeAggregate(op.stmt, op._decoder)
  }

  // ========== GroupedAggregateOp (1 type) ==========
  // GroupedAggregateQuery

  given groupedAggregateOpExecute[Op <: GroupedAggregateOp[R], R]: Aux[Op, List[R]] = new Execute[Op] {
    type Result = List[R]
    def run(op: Op): ZIO[DbContext[Dialect], SQLException, List[R]] =
      QueryExecutor.executeGroupedAggregate(op.stmt, op._decoder)
  }

  // ========== InsertOp (1 type) ==========
  // InsertAction

  given insertOpExecute[Op <: InsertOp]: Aux[Op, Long] = new Execute[Op] {
    type Result = Long
    def run(op: Op): ZIO[DbContext[Dialect], SQLException, Long] =
      if op.getIsNoOp then ZIO.succeed(0L)
      else QueryExecutor.executeInsert(op.stmt)
  }

  // ========== UpdateOp (1 type) ==========
  // UpdateAction

  given updateOpExecute[Op <: UpdateOp]: Aux[Op, Long] = new Execute[Op] {
    type Result = Long
    def run(op: Op): ZIO[DbContext[Dialect], SQLException, Long] =
      QueryExecutor.executeUpdate(op.stmt)
  }

  // ========== DeleteOp (1 type) ==========
  // DeleteAction

  given deleteOpExecute[Op <: DeleteOp]: Aux[Op, Long] = new Execute[Op] {
    type Result = Long
    def run(op: Op): ZIO[DbContext[Dialect], SQLException, Long] =
      QueryExecutor.executeDelete(op.stmt)
  }

  // ========== InsertReturningOp (1 type) ==========
  // InsertReturning

  given insertReturningOpExecute[Op <: InsertReturningOp[R], R]: Aux[Op, R] = new Execute[Op] {
    type Result = R
    def run(op: Op): ZIO[DbContext[Dialect], SQLException, R] =
      QueryExecutor.executeInsertReturning(op.stmt, op.getDecoder)
  }

  // ========== RawQuery (special handling) ==========
  // RawQuery doesn't use AST, holds raw SQL string directly.

  given rawQueryExecute[T]: Aux[RawQuery[T], List[T]] = new Execute[RawQuery[T]] {
    type Result = List[T]
    def run(op: RawQuery[T]): ZIO[DbContext[Dialect], SQLException, List[T]] =
      ZIO.serviceWithZIO[DbContext[Dialect]] { ctx =>
        ctx.withConnection { conn =>
          val stmt = conn.prepareStatement(op.sqlString)
          try {
            QueryExecutor.setParameters(stmt, op.parameters)
            val rs = stmt.executeQuery()
            try {
              val buffer = scala.collection.mutable.ListBuffer[T]()
              while (rs.next()) {
                buffer += op.decoder.decode(rs, 0)
              }
              buffer.toList
            } finally {
              rs.close()
            }
          } finally {
            stmt.close()
          }
        }
      }
  }

  // ========== Extension methods ==========

  extension [Op](op: Op)
    /** Execute the operation and return the result */
    def execute(using e: Execute[Op]): ZIO[DbContext[Dialect], SQLException, e.Result] =
      e.run(op)

  // ========== Convenience methods for List-returning queries ==========

  extension [Op, T](op: Op)(using e: Aux[Op, List[T]])
    /** Execute and return single result (fail if not exactly one) */
    def executeSingle: ZIO[DbContext[Dialect], SQLException, T] =
      e.run(op).flatMap(singleResult)

    /** Execute and return Option */
    def executeOption: ZIO[DbContext[Dialect], SQLException, Option[T]] =
      e.run(op).map(_.headOption)

  // ========== Convenience methods for InsertReturning ==========

  extension [R](op: InsertReturning[R])
    /** Execute insert and return the generated value as Option */
    def executeOption: ZIO[DbContext[Dialect], SQLException, Option[R]] =
      QueryExecutor.executeInsertReturningOption(op.stmt, op.getDecoder)

  // ========== Helper ==========

  private def singleResult[T](results: List[T]): ZIO[Any, SQLException, T] =
    results match {
      case head :: Nil => ZIO.succeed(head)
      case Nil         => ZIO.fail(new SQLException("Expected single result but got none"))
      case _           => ZIO.fail(new SQLException(s"Expected single result but got ${results.size}"))
    }
}
