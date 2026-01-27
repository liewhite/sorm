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
  def run(op: Op, query: Query[?]): Either[SQLException, Result]
}

object Execute {
  type Aux[Op, R] = Execute[Op] { type Result = R }

  // ========== SELECT Operations (7 types unified) ==========
  // TableQuery, FilteredQuery, MappedQuery, SortedQuery, LimitedQuery, DistinctQuery, JoinedQuery

  given selectOpExecute[Op <: SelectOp[T], T]: Aux[Op, List[T]] = new Execute[Op] {
    type Result = List[T]
    def run(op: Op, query: Query[?]): Either[SQLException, List[T]] =
      QueryExecutor.executeSelect(op.stmt, op.decoder, query)
  }

  // ========== AggregateOp (1 type) ==========
  // AggregateQuery

  given aggregateOpExecute[Op <: AggregateOp[R], R]: Aux[Op, R] = new Execute[Op] {
    type Result = R
    def run(op: Op, query: Query[?]): Either[SQLException, R] =
      QueryExecutor.executeAggregate(op.stmt, op._decoder, query)
  }

  // ========== GroupedAggregateOp (1 type) ==========
  // GroupedAggregateQuery

  given groupedAggregateOpExecute[Op <: GroupedAggregateOp[R], R]: Aux[Op, List[R]] = new Execute[Op] {
    type Result = List[R]
    def run(op: Op, query: Query[?]): Either[SQLException, List[R]] =
      QueryExecutor.executeGroupedAggregate(op.stmt, op._decoder, query)
  }

  // ========== InsertOp (1 type) ==========
  // InsertAction

  given insertOpExecute[Op <: InsertOp]: Aux[Op, Long] = new Execute[Op] {
    type Result = Long
    def run(op: Op, query: Query[?]): Either[SQLException, Long] =
      if op.getIsNoOp then Right(0L)
      else QueryExecutor.executeInsert(op.stmt, query)
  }

  // ========== UpdateOp (1 type) ==========
  // UpdateAction

  given updateOpExecute[Op <: UpdateOp]: Aux[Op, Long] = new Execute[Op] {
    type Result = Long
    def run(op: Op, query: Query[?]): Either[SQLException, Long] =
      QueryExecutor.executeUpdate(op.stmt, query)
  }

  // ========== DeleteOp (1 type) ==========
  // DeleteAction

  given deleteOpExecute[Op <: DeleteOp]: Aux[Op, Long] = new Execute[Op] {
    type Result = Long
    def run(op: Op, query: Query[?]): Either[SQLException, Long] =
      QueryExecutor.executeDelete(op.stmt, query)
  }

  // ========== InsertReturningOp (1 type) ==========
  // InsertReturning

  given insertReturningOpExecute[Op <: InsertReturningOp[R], R]: Aux[Op, R] = new Execute[Op] {
    type Result = R
    def run(op: Op, query: Query[?]): Either[SQLException, R] =
      QueryExecutor.executeInsertReturning(op.stmt, op.getDecoder, query)
  }

  // ========== RawQuery (special handling) ==========
  // RawQuery doesn't use AST, holds raw SQL string directly.

  given rawQueryExecute[T]: Aux[RawQuery[T], List[T]] = new Execute[RawQuery[T]] {
    type Result = List[T]
    def run(op: RawQuery[T], query: Query[?]): Either[SQLException, List[T]] =
      query.withConnection { conn =>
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

  // ========== Extension Methods ==========
  // 允许直接在 DSL 操作上调用 .execute
  //
  // 使用方式:
  // given q: Query[H2Dialect.type] = Query.h2InMemory("test")
  // query[User].filter(_.age > 18).execute  // 自动推导返回 Either[SQLException, List[User]]
  //
  // 或显式传入:
  // query[User].filter(_.age > 18).execute(using myQuery)

  extension [Op](op: Op)
    /** 执行操作，返回类型由 Execute 类型类自动推导 */
    def execute(using q: Query[?], e: Execute[Op]): Either[SQLException, e.Result] =
      e.run(op, q)

    /** 执行并期望单个结果 */
    def executeSingle[T](using q: Query[?], e: Execute.Aux[Op, List[T]]): Either[SQLException, T] =
      e.run(op, q).flatMap(singleResult)

    /** 执行并返回可选结果 */
    def executeOption[T](using q: Query[?], e: Execute.Aux[Op, List[T]]): Either[SQLException, Option[T]] =
      e.run(op, q).map(_.headOption)
}
