package sorm.query

import sorm.action.*
import sorm.ast.SelectStmt
import sorm.codec.Decoder
import sorm.dialect.Dialect
import sorm.query.dsl.RawQuery
import sorm.query.executor.QueryExecutor
import sorm.{SelectOp, AggregateOp, GroupedAggregateOp, InsertOp, UpdateOp, DeleteOp, InsertReturningOp}
import java.sql.SQLException

/** Execute 类型类 - 所有查询/动作的统一执行接口
  *
  * 使用 marker traits (SelectOp, AggregateOp 等) 分组相似类型，
  * 返回 Either[SQLException, Result]。
  *
  * Example:
  * {{{
  * val ctx = DBContext(config, H2Dialect)
  *
  * // SELECT - List[User]
  * ctx.execute(ctx.table[User].filter(_.age > 18))
  *
  * // Aggregate - Long
  * ctx.execute(ctx.table[User].count)
  *
  * // INSERT - Long
  * ctx.execute(ctx.table[User].insert(user))
  *
  * // UPDATE - Long
  * ctx.execute(ctx.table[User].filter(_.id == 1L).update(_.copy(name = "x")))
  * }}}
  */
trait Execute[Op] {
  type Result
  def run(op: Op, ctx: DBContext[?]): Either[SQLException, Result]
}

object Execute {
  type Aux[Op, R] = Execute[Op] { type Result = R }

  // ========== SELECT Operations (7 types unified) ==========
  // TableQuery, FilteredQuery, MappedQuery, SortedQuery, LimitedQuery, DistinctQuery, JoinedQuery

  given selectOpExecute[Op <: SelectOp[T], T]: Aux[Op, List[T]] = new Execute[Op] {
    type Result = List[T]
    def run(op: Op, ctx: DBContext[?]): Either[SQLException, List[T]] =
      QueryExecutor.executeSelect(op.stmt, op.decoder, ctx)
  }

  // ========== AggregateOp (1 type) ==========
  // AggregateQuery

  given aggregateOpExecute[Op <: AggregateOp[R], R]: Aux[Op, R] = new Execute[Op] {
    type Result = R
    def run(op: Op, ctx: DBContext[?]): Either[SQLException, R] =
      QueryExecutor.executeAggregate(op.stmt, op._decoder, ctx)
  }

  // ========== GroupedAggregateOp (1 type) ==========
  // GroupedAggregateQuery

  given groupedAggregateOpExecute[Op <: GroupedAggregateOp[R], R]: Aux[Op, List[R]] = new Execute[Op] {
    type Result = List[R]
    def run(op: Op, ctx: DBContext[?]): Either[SQLException, List[R]] =
      QueryExecutor.executeGroupedAggregate(op.stmt, op._decoder, ctx)
  }

  // ========== InsertOp (1 type) ==========
  // InsertAction

  given insertOpExecute[Op <: InsertOp]: Aux[Op, Long] = new Execute[Op] {
    type Result = Long
    def run(op: Op, ctx: DBContext[?]): Either[SQLException, Long] =
      if op.getIsNoOp then Right(0L)
      else QueryExecutor.executeInsert(op.stmt, ctx)
  }

  // ========== UpdateOp (1 type) ==========
  // UpdateAction

  given updateOpExecute[Op <: UpdateOp]: Aux[Op, Long] = new Execute[Op] {
    type Result = Long
    def run(op: Op, ctx: DBContext[?]): Either[SQLException, Long] =
      QueryExecutor.executeUpdate(op.stmt, ctx)
  }

  // ========== DeleteOp (1 type) ==========
  // DeleteAction

  given deleteOpExecute[Op <: DeleteOp]: Aux[Op, Long] = new Execute[Op] {
    type Result = Long
    def run(op: Op, ctx: DBContext[?]): Either[SQLException, Long] =
      QueryExecutor.executeDelete(op.stmt, ctx)
  }

  // ========== InsertReturningOp (1 type) ==========
  // InsertReturning

  given insertReturningOpExecute[Op <: InsertReturningOp[R], R]: Aux[Op, R] = new Execute[Op] {
    type Result = R
    def run(op: Op, ctx: DBContext[?]): Either[SQLException, R] =
      QueryExecutor.executeInsertReturning(op.stmt, op.getDecoder, ctx)
  }

  // ========== RawQuery (special handling) ==========
  // RawQuery doesn't use AST, holds raw SQL string directly.

  given rawQueryExecute[T]: Aux[RawQuery[T], List[T]] = new Execute[RawQuery[T]] {
    type Result = List[T]
    def run(op: RawQuery[T], ctx: DBContext[?]): Either[SQLException, List[T]] =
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

  // ========== Helper ==========

  private def singleResult[T](results: List[T]): Either[SQLException, T] =
    results match {
      case head :: Nil => Right(head)
      case Nil         => Left(new SQLException("Expected single result but got none"))
      case _           => Left(new SQLException(s"Expected single result but got ${results.size}"))
    }

}
