package sorm.query

import sorm.action.*
import sorm.ast.SelectStmt
import sorm.codec.Decoder
import sorm.connection.DbContext
import sorm.dialect.Dialect
import zio.*
import java.sql.SQLException

/** Execute type class - unified execution interface for all query/action types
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

  // Helper method to create Execute instances for SELECT queries
  private def selectExecute[Q](
    getStmt: Q => SelectStmt,
    getDecoder: Q => Decoder[?]
  ): Aux[Q, List[?]] = new Execute[Q] {
    type Result = List[?]
    def run(op: Q): ZIO[DbContext[Dialect], SQLException, List[?]] =
      QueryExecutor.executeSelect(getStmt(op), getDecoder(op).asInstanceOf[Decoder[Any]])
  }

  // ========== SELECT Query Types ==========

  given tableQueryExecute[T <: Product, D <: Dialect]: Aux[TableQuery[T, D], List[T]] = new Execute[TableQuery[T, D]] {
    type Result = List[T]
    def run(op: TableQuery[T, D]): ZIO[DbContext[Dialect], SQLException, List[T]] =
      QueryExecutor.executeSelect(op.stmt, op.decoder)
  }

  given filteredQueryExecute[T <: Product]: Aux[FilteredQuery[T], List[T]] = new Execute[FilteredQuery[T]] {
    type Result = List[T]
    def run(op: FilteredQuery[T]): ZIO[DbContext[Dialect], SQLException, List[T]] =
      QueryExecutor.executeSelect(op.stmt, op.decoder)
  }

  given mappedQueryExecute[R]: Aux[MappedQuery[R], List[R]] = new Execute[MappedQuery[R]] {
    type Result = List[R]
    def run(op: MappedQuery[R]): ZIO[DbContext[Dialect], SQLException, List[R]] =
      QueryExecutor.executeSelect(op.stmt, op.decoder)
  }

  given sortedQueryExecute[T]: Aux[SortedQuery[T], List[T]] = new Execute[SortedQuery[T]] {
    type Result = List[T]
    def run(op: SortedQuery[T]): ZIO[DbContext[Dialect], SQLException, List[T]] =
      QueryExecutor.executeSelect(op.stmt, op.decoder)
  }

  given limitedQueryExecute[T]: Aux[LimitedQuery[T], List[T]] = new Execute[LimitedQuery[T]] {
    type Result = List[T]
    def run(op: LimitedQuery[T]): ZIO[DbContext[Dialect], SQLException, List[T]] =
      QueryExecutor.executeSelect(op.stmt, op.decoder)
  }

  given distinctQueryExecute[T]: Aux[DistinctQuery[T], List[T]] = new Execute[DistinctQuery[T]] {
    type Result = List[T]
    def run(op: DistinctQuery[T]): ZIO[DbContext[Dialect], SQLException, List[T]] =
      QueryExecutor.executeSelect(op.stmt, op.decoder)
  }

  given joinedQueryExecute[L <: Product, R <: Product]: Aux[JoinedQuery[L, R], List[(L, R)]] = new Execute[JoinedQuery[L, R]] {
    type Result = List[(L, R)]
    def run(op: JoinedQuery[L, R]): ZIO[DbContext[Dialect], SQLException, List[(L, R)]] =
      QueryExecutor.executeSelect(op.stmt, op.decoder)
  }

  // ========== AggregateQuery ==========

  given aggregateExecute[R]: Aux[AggregateQuery[R], R] = new Execute[AggregateQuery[R]] {
    type Result = R
    def run(op: AggregateQuery[R]): ZIO[DbContext[Dialect], SQLException, R] =
      QueryExecutor.executeAggregate(op.stmt, op._decoder)
  }

  // ========== GroupedAggregateQuery ==========

  given groupedAggregateExecute[R]: Aux[GroupedAggregateQuery[R], List[R]] = new Execute[GroupedAggregateQuery[R]] {
    type Result = List[R]
    def run(op: GroupedAggregateQuery[R]): ZIO[DbContext[Dialect], SQLException, List[R]] =
      QueryExecutor.executeGroupedAggregate(op.stmt, op._decoder)
  }

  // ========== InsertAction ==========

  given insertExecute[T <: Product, D <: Dialect]: Aux[InsertAction[T, D], Long] = new Execute[InsertAction[T, D]] {
    type Result = Long
    def run(op: InsertAction[T, D]): ZIO[DbContext[Dialect], SQLException, Long] =
      if op.getIsNoOp then ZIO.succeed(0L)
      else QueryExecutor.executeInsert(op.stmt)
  }

  // ========== InsertReturning ==========

  given insertReturningExecute[R]: Aux[InsertReturning[R], R] = new Execute[InsertReturning[R]] {
    type Result = R
    def run(op: InsertReturning[R]): ZIO[DbContext[Dialect], SQLException, R] =
      QueryExecutor.executeInsertReturning(op.stmt, op.getDecoder)
  }

  // ========== UpdateAction ==========

  given updateExecute[T]: Aux[UpdateAction[T], Long] = new Execute[UpdateAction[T]] {
    type Result = Long
    def run(op: UpdateAction[T]): ZIO[DbContext[Dialect], SQLException, Long] =
      QueryExecutor.executeUpdate(op.stmt)
  }

  // ========== DeleteAction ==========

  given deleteExecute[T]: Aux[DeleteAction[T], Long] = new Execute[DeleteAction[T]] {
    type Result = Long
    def run(op: DeleteAction[T]): ZIO[DbContext[Dialect], SQLException, Long] =
      QueryExecutor.executeDelete(op.stmt)
  }

  // ========== RawQuery ==========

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

  // ========== Convenience methods for SELECT queries ==========

  extension [T <: Product, D <: Dialect](op: TableQuery[T, D])
    def executeSingle: ZIO[DbContext[Dialect], SQLException, T] =
      op.execute.flatMap(singleResult)
    def executeOption: ZIO[DbContext[Dialect], SQLException, Option[T]] =
      op.execute.map(_.headOption)

  extension [T <: Product](op: FilteredQuery[T])
    def executeSingle: ZIO[DbContext[Dialect], SQLException, T] =
      op.execute.flatMap(singleResult)
    def executeOption: ZIO[DbContext[Dialect], SQLException, Option[T]] =
      op.execute.map(_.headOption)

  extension [R](op: MappedQuery[R])
    def executeSingle: ZIO[DbContext[Dialect], SQLException, R] =
      op.execute.flatMap(singleResult)
    def executeOption: ZIO[DbContext[Dialect], SQLException, Option[R]] =
      op.execute.map(_.headOption)

  extension [T](op: SortedQuery[T])
    def executeSingle: ZIO[DbContext[Dialect], SQLException, T] =
      op.execute.flatMap(singleResult)
    def executeOption: ZIO[DbContext[Dialect], SQLException, Option[T]] =
      op.execute.map(_.headOption)

  extension [T](op: LimitedQuery[T])
    def executeSingle: ZIO[DbContext[Dialect], SQLException, T] =
      op.execute.flatMap(singleResult)
    def executeOption: ZIO[DbContext[Dialect], SQLException, Option[T]] =
      op.execute.map(_.headOption)

  extension [T](op: DistinctQuery[T])
    def executeSingle: ZIO[DbContext[Dialect], SQLException, T] =
      op.execute.flatMap(singleResult)
    def executeOption: ZIO[DbContext[Dialect], SQLException, Option[T]] =
      op.execute.map(_.headOption)

  extension [L <: Product, R <: Product](op: JoinedQuery[L, R])
    def executeSingle: ZIO[DbContext[Dialect], SQLException, (L, R)] =
      op.execute.flatMap(singleResult)
    def executeOption: ZIO[DbContext[Dialect], SQLException, Option[(L, R)]] =
      op.execute.map(_.headOption)

  extension [T](op: RawQuery[T])
    def executeSingle: ZIO[DbContext[Dialect], SQLException, T] =
      op.execute.flatMap(singleResult)
    def executeOption: ZIO[DbContext[Dialect], SQLException, Option[T]] =
      op.execute.map(_.headOption)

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
