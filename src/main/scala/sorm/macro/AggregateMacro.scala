package sorm.`macro`

import scala.quoted.*
import sorm.query.*
import sorm.codec.Decoder
import sorm.dialect.Dialect

/** 聚合操作宏
  *
  * 宏只负责提取字段名，实际聚合逻辑由 AggregateBuilder 处理。
  * 通过 Aggregatable type class 实现统一的运行时处理。
  */
object AggregateMacro {

  import MacroHelpers.*

  // ========== 通用辅助方法 ==========

  /** 提取字段名并调用 AggregateBuilder 方法（带字段参数）*/
  private def buildFieldAggregate[Q: Type, T <: Product : Type, R: Type, Result: Type](
    queryExpr: Expr[Q],
    fieldExpr: Expr[T => R],
    builderCall: (Expr[Q], Expr[String]) => Expr[Result]
  )(using Quotes): Expr[Result] = {
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    builderCall(queryExpr, Expr(fieldName))
  }

  /** 提取字段名、Decoder 并调用 AggregateBuilder 方法（用于 MIN/MAX）*/
  private def buildFieldAggregateWithDecoder[Q: Type, T <: Product : Type, R: Type, Result: Type](
    queryExpr: Expr[Q],
    fieldExpr: Expr[T => R],
    builderCall: (Expr[Q], Expr[String], Expr[Decoder[R]]) => Expr[Result]
  )(using Quotes): Expr[Result] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }
    builderCall(queryExpr, Expr(fieldName), decoder)
  }

  // ========== SUM ==========

  /** SUM on TableQuery */
  def sumTableImpl[T <: Product : Type, D <: Dialect : Type, R: Type](
    queryExpr: Expr[TableQuery[T, D]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] =
    buildFieldAggregate[TableQuery[T, D], T, R, AggregateQuery[Option[BigDecimal]]](
      queryExpr, fieldExpr,
      (q, f) => '{ AggregateBuilder.sum($q, $f) }
    )

  /** SUM on FilteredQuery */
  def sumFilteredImpl[T <: Product : Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] =
    buildFieldAggregate[FilteredQuery[T], T, R, AggregateQuery[Option[BigDecimal]]](
      queryExpr, fieldExpr,
      (q, f) => '{ AggregateBuilder.sum($q, $f) }
    )

  /** SUM on GroupedQuery */
  def sumGroupedImpl[T <: Product : Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[BigDecimal])]] =
    buildFieldAggregate[GroupedQuery[T, K], T, R, GroupedAggregateQuery[(K, Option[BigDecimal])]](
      queryExpr, fieldExpr,
      (q, f) => '{ AggregateBuilder.sum($q, $f) }
    )

  // ========== AVG ==========

  /** AVG on TableQuery */
  def avgTableImpl[T <: Product : Type, D <: Dialect : Type, R: Type](
    queryExpr: Expr[TableQuery[T, D]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] =
    buildFieldAggregate[TableQuery[T, D], T, R, AggregateQuery[Option[BigDecimal]]](
      queryExpr, fieldExpr,
      (q, f) => '{ AggregateBuilder.avg($q, $f) }
    )

  /** AVG on FilteredQuery */
  def avgFilteredImpl[T <: Product : Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] =
    buildFieldAggregate[FilteredQuery[T], T, R, AggregateQuery[Option[BigDecimal]]](
      queryExpr, fieldExpr,
      (q, f) => '{ AggregateBuilder.avg($q, $f) }
    )

  /** AVG on GroupedQuery */
  def avgGroupedImpl[T <: Product : Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[BigDecimal])]] =
    buildFieldAggregate[GroupedQuery[T, K], T, R, GroupedAggregateQuery[(K, Option[BigDecimal])]](
      queryExpr, fieldExpr,
      (q, f) => '{ AggregateBuilder.avg($q, $f) }
    )

  // ========== MIN ==========

  /** MIN on TableQuery */
  def minTableImpl[T <: Product : Type, D <: Dialect : Type, R: Type](
    queryExpr: Expr[TableQuery[T, D]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] =
    buildFieldAggregateWithDecoder[TableQuery[T, D], T, R, AggregateQuery[Option[R]]](
      queryExpr, fieldExpr,
      (q, f, dec) => '{ AggregateBuilder.min($q, $f, $dec) }
    )

  /** MIN on FilteredQuery */
  def minFilteredImpl[T <: Product : Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] =
    buildFieldAggregateWithDecoder[FilteredQuery[T], T, R, AggregateQuery[Option[R]]](
      queryExpr, fieldExpr,
      (q, f, dec) => '{ AggregateBuilder.min($q, $f, $dec) }
    )

  /** MIN on GroupedQuery */
  def minGroupedImpl[T <: Product : Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[R])]] =
    buildFieldAggregateWithDecoder[GroupedQuery[T, K], T, R, GroupedAggregateQuery[(K, Option[R])]](
      queryExpr, fieldExpr,
      (q, f, dec) => '{ AggregateBuilder.min($q, $f, $dec) }
    )

  // ========== MAX ==========

  /** MAX on TableQuery */
  def maxTableImpl[T <: Product : Type, D <: Dialect : Type, R: Type](
    queryExpr: Expr[TableQuery[T, D]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] =
    buildFieldAggregateWithDecoder[TableQuery[T, D], T, R, AggregateQuery[Option[R]]](
      queryExpr, fieldExpr,
      (q, f, dec) => '{ AggregateBuilder.max($q, $f, $dec) }
    )

  /** MAX on FilteredQuery */
  def maxFilteredImpl[T <: Product : Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] =
    buildFieldAggregateWithDecoder[FilteredQuery[T], T, R, AggregateQuery[Option[R]]](
      queryExpr, fieldExpr,
      (q, f, dec) => '{ AggregateBuilder.max($q, $f, $dec) }
    )

  /** MAX on GroupedQuery */
  def maxGroupedImpl[T <: Product : Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[R])]] =
    buildFieldAggregateWithDecoder[GroupedQuery[T, K], T, R, GroupedAggregateQuery[(K, Option[R])]](
      queryExpr, fieldExpr,
      (q, f, dec) => '{ AggregateBuilder.max($q, $f, $dec) }
    )

  // ========== HAVING ==========

  /** Type-safe HAVING clause on GroupedAggregateQuery
    *
    * Parses lambda like (key, aggValue) => aggValue > 1000
    * and generates HAVING clause.
    */
  def havingImpl[R: Type](
    queryExpr: Expr[GroupedAggregateQuery[R]],
    predicate: Expr[R => Boolean]
  )(using Quotes): Expr[GroupedAggregateQuery[R]] = {
    import quotes.reflect.*

    // Get the underlying SelectStmt
    val stmtExpr = '{ $queryExpr._stmt }

    // Parse the predicate lambda
    val predicateTerm = predicate.asTerm

    predicateTerm match {
      case Lambda(params, body) if params.length == 1 =>
        // R is a tuple type (e.g., (String, Long) or (Int, Option[BigDecimal]))
        val param = params.head

        // Extract column references: we need to map parameter access to SELECT columns
        // For grouped aggregates, the SELECT has:
        // - First N columns: group keys
        // - Last column: aggregate value (aliased as "agg" or "cnt")

        // Parse the condition body
        val conditionExpr = parseGroupedHavingCondition(body, param.symbol)

        // Create new statement with HAVING clause
        val newStmt = '{
          val stmt = $stmtExpr
          stmt.copy(having = Some($conditionExpr))
        }

        '{ new GroupedAggregateQuery[R]($newStmt, $queryExpr._decoder, $queryExpr.dialect) }

      case _ =>
        report.errorAndAbort(s"having expects a lambda: (tuple) => condition. Got: ${predicateTerm.show}")
    }
  }

  /** Parse HAVING condition for grouped aggregate queries
    *
    * Maps tuple field access to column references:
    * - _1, _2, ..., _N -> group key columns
    * - Last field -> aggregate column ("agg" or "cnt")
    */
  private def parseGroupedHavingCondition(using Quotes)(body: quotes.reflect.Term, paramSymbol: quotes.reflect.Symbol): Expr[sorm.ast.ValueExpr] = {
    import quotes.reflect.*
    import sorm.ast.{Literal as AstLiteral, *}

    def go(term: Term): Expr[sorm.ast.ValueExpr] = term match {
      // Tuple access: (param)._1, (param)._2, etc.
      case Select(Ident(name), fieldName) if name == paramSymbol.name =>
        // Extract tuple index from field name (_1, _2, ...)
        if fieldName.startsWith("_") then
          val tupleIndex = fieldName.substring(1).toIntOption.getOrElse {
            report.errorAndAbort(s"Invalid tuple field access: $fieldName")
          }
          // Index 1 = first field = first SELECT column (group key or aggregate)
          // For now, we'll use column position, but this is fragile
          // TODO: Better approach is to track column names explicitly
          if tupleIndex == 2 then
            // Second field is typically the aggregate value
            '{ ColumnRef("agg") }
          else
            // First field is the group key
            // This is a simplification; we'd need to know the actual column name
            '{ ColumnRef("__groupkey__") }
        else
          report.errorAndAbort(s"Expected tuple field access (_1, _2), got: $fieldName")

      // Comparison operators
      case Apply(Select(lhs, ">"), List(rhs)) =>
        val lhsExpr = go(lhs)
        val rhsExpr = go(rhs)
        '{ BinaryOp($lhsExpr, BinaryOperator.Gt, $rhsExpr) }

      case Apply(Select(lhs, ">="), List(rhs)) =>
        val lhsExpr = go(lhs)
        val rhsExpr = go(rhs)
        '{ BinaryOp($lhsExpr, BinaryOperator.Ge, $rhsExpr) }

      case Apply(Select(lhs, "<"), List(rhs)) =>
        val lhsExpr = go(lhs)
        val rhsExpr = go(rhs)
        '{ BinaryOp($lhsExpr, BinaryOperator.Lt, $rhsExpr) }

      case Apply(Select(lhs, "<="), List(rhs)) =>
        val lhsExpr = go(lhs)
        val rhsExpr = go(rhs)
        '{ BinaryOp($lhsExpr, BinaryOperator.Le, $rhsExpr) }

      case Apply(Select(lhs, "=="), List(rhs)) =>
        val lhsExpr = go(lhs)
        val rhsExpr = go(rhs)
        '{ BinaryOp($lhsExpr, BinaryOperator.Eq, $rhsExpr) }

      case Apply(Select(lhs, "!="), List(rhs)) =>
        val lhsExpr = go(lhs)
        val rhsExpr = go(rhs)
        '{ BinaryOp($lhsExpr, BinaryOperator.Ne, $rhsExpr) }

      // Logical operators
      case Apply(Select(lhs, "&&"), List(rhs)) =>
        val lhsExpr = go(lhs)
        val rhsExpr = go(rhs)
        '{ BinaryOp($lhsExpr, BinaryOperator.And, $rhsExpr) }

      case Apply(Select(lhs, "||"), List(rhs)) =>
        val lhsExpr = go(lhs)
        val rhsExpr = go(rhs)
        '{ BinaryOp($lhsExpr, BinaryOperator.Or, $rhsExpr) }

      // Literals
      case Literal(IntConstant(n)) => '{ AstLiteral(sorm.ast.SqlParam.IntP(${ Expr(n) })) }
      case Literal(LongConstant(n)) => '{ AstLiteral(sorm.ast.SqlParam.LongP(${ Expr(n) })) }
      case Literal(DoubleConstant(n)) => '{ AstLiteral(sorm.ast.SqlParam.DoubleP(${ Expr(n) })) }
      case Literal(FloatConstant(n)) => '{ AstLiteral(sorm.ast.SqlParam.FloatP(${ Expr(n) })) }
      case Literal(StringConstant(s)) => '{ AstLiteral(sorm.ast.SqlParam.StringP(${ Expr(s) })) }
      case Literal(BooleanConstant(b)) => '{ AstLiteral(sorm.ast.SqlParam.BooleanP(${ Expr(b) })) }

      case _ =>
        report.errorAndAbort(s"Unsupported HAVING condition: ${term.show}")
    }

    go(body)
  }
}
