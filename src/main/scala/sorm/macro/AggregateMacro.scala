package sorm.`macro`

import scala.quoted.*
import sorm.query.dsl.*
import sorm.codec.Decoder
import sorm.dialect.Dialect

/** 聚合操作宏
  *
  * 宏只负责提取字段名并生成对 Aggregatable trait 方法的调用。
  * 实际聚合逻辑在 Aggregatable trait 中实现。
  */
object AggregateMacro {

  import MacroHelpers.*

  // ========== Sum ==========

  /** SUM on TableQuery */
  def sumTableImpl[T <: Product : Type, D <: Dialect : Type, R: Type](
    queryExpr: Expr[TableQuery[T, D]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] = {
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    '{ $queryExpr.sumByField(${ Expr(fieldName) }) }
  }

  /** SUM on FilteredQuery */
  def sumFilteredImpl[T <: Product : Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] = {
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    '{ $queryExpr.sumByField(${ Expr(fieldName) }) }
  }

  /** SUM on GroupedQuery */
  def sumGroupedImpl[T <: Product : Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[BigDecimal])]] = {
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    '{ $queryExpr.sumByField(${ Expr(fieldName) }) }
  }

  // ========== Avg ==========

  /** AVG on TableQuery */
  def avgTableImpl[T <: Product : Type, D <: Dialect : Type, R: Type](
    queryExpr: Expr[TableQuery[T, D]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] = {
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    '{ $queryExpr.avgByField(${ Expr(fieldName) }) }
  }

  /** AVG on FilteredQuery */
  def avgFilteredImpl[T <: Product : Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] = {
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    '{ $queryExpr.avgByField(${ Expr(fieldName) }) }
  }

  /** AVG on GroupedQuery */
  def avgGroupedImpl[T <: Product : Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[BigDecimal])]] = {
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    '{ $queryExpr.avgByField(${ Expr(fieldName) }) }
  }

  // ========== Min ==========

  /** MIN on TableQuery */
  def minTableImpl[T <: Product : Type, D <: Dialect : Type, R: Type](
    queryExpr: Expr[TableQuery[T, D]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }
    '{ $queryExpr.minByField(${ Expr(fieldName) }, $decoder) }
  }

  /** MIN on FilteredQuery */
  def minFilteredImpl[T <: Product : Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }
    '{ $queryExpr.minByField(${ Expr(fieldName) }, $decoder) }
  }

  /** MIN on GroupedQuery */
  def minGroupedImpl[T <: Product : Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[R])]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }
    '{ $queryExpr.minByField(${ Expr(fieldName) }, $decoder) }
  }

  // ========== Max ==========

  /** MAX on TableQuery */
  def maxTableImpl[T <: Product : Type, D <: Dialect : Type, R: Type](
    queryExpr: Expr[TableQuery[T, D]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }
    '{ $queryExpr.maxByField(${ Expr(fieldName) }, $decoder) }
  }

  /** MAX on FilteredQuery */
  def maxFilteredImpl[T <: Product : Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }
    '{ $queryExpr.maxByField(${ Expr(fieldName) }, $decoder) }
  }

  /** MAX on GroupedQuery */
  def maxGroupedImpl[T <: Product : Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[R])]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }
    '{ $queryExpr.maxByField(${ Expr(fieldName) }, $decoder) }
  }

  // ========== HAVING ==========

  /** Type-safe HAVING clause on GroupedAggregateQuery */
  def havingImpl[R: Type](
    queryExpr: Expr[GroupedAggregateQuery[R]],
    predicate: Expr[R => Boolean]
  )(using Quotes): Expr[GroupedAggregateQuery[R]] = {
    import quotes.reflect.*

    val stmtExpr = '{ $queryExpr._stmt }
    val predicateTerm = predicate.asTerm

    predicateTerm match {
      case Lambda(params, body) if params.length == 1 =>
        val param = params.head
        val conditionExpr = parseGroupedHavingCondition(body, param.symbol)

        val newStmt = '{
          val stmt = $stmtExpr
          stmt.copy(having = Some($conditionExpr))
        }

        '{ new GroupedAggregateQuery[R]($newStmt, $queryExpr._decoder, $queryExpr.dialect) }

      case _ =>
        report.errorAndAbort(s"having expects a lambda: (tuple) => condition. Got: ${predicateTerm.show}")
    }
  }

  /** Parse HAVING condition for grouped aggregate queries */
  private def parseGroupedHavingCondition(using Quotes)(body: quotes.reflect.Term, paramSymbol: quotes.reflect.Symbol): Expr[sorm.ast.ValueExpr] = {
    import quotes.reflect.*
    import sorm.ast.{Literal as AstLiteral, *}

    def go(term: Term): Expr[sorm.ast.ValueExpr] = term match {
      case Select(Ident(name), fieldName) if name == paramSymbol.name =>
        if fieldName.startsWith("_") then
          val tupleIndex = fieldName.substring(1).toIntOption.getOrElse {
            report.errorAndAbort(s"Invalid tuple field access: $fieldName")
          }
          if tupleIndex == 2 then
            '{ ColumnRef("agg") }
          else
            '{ ColumnRef("__groupkey__") }
        else
          report.errorAndAbort(s"Expected tuple field access (_1, _2), got: $fieldName")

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

      case Apply(Select(lhs, "&&"), List(rhs)) =>
        val lhsExpr = go(lhs)
        val rhsExpr = go(rhs)
        '{ BinaryOp($lhsExpr, BinaryOperator.And, $rhsExpr) }

      case Apply(Select(lhs, "||"), List(rhs)) =>
        val lhsExpr = go(lhs)
        val rhsExpr = go(rhs)
        '{ BinaryOp($lhsExpr, BinaryOperator.Or, $rhsExpr) }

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
