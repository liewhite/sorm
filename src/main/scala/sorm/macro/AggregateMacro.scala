package sorm.`macro`

import scala.quoted.*
import sorm.query.*
import sorm.codec.Decoder

/** 聚合操作宏
  *
  * 宏只负责提取字段名，实际聚合逻辑由 AggregateBuilder 处理。
  * 通过 Aggregatable type class 实现统一的运行时处理。
  */
object AggregateMacro {

  import MacroHelpers.*

  // ========== COUNT (不需要字段) ==========

  /** COUNT on TableQuery */
  def countTableImpl[T: Type](queryExpr: Expr[TableQuery[T]])(using Quotes): Expr[AggregateQuery[Long]] =
    '{ AggregateBuilder.count($queryExpr) }

  /** COUNT on FilteredQuery */
  def countFilteredImpl[T: Type](queryExpr: Expr[FilteredQuery[T]])(using Quotes): Expr[AggregateQuery[Long]] =
    '{ AggregateBuilder.count($queryExpr) }

  /** COUNT on GroupedQuery - 保持原有实现，因为返回类型不同 */
  // GroupedQuery.count 已在 GroupedQuery 类中定义

  // ========== SUM ==========

  /** SUM on TableQuery */
  def sumTableImpl[T: Type, R: Type](
    queryExpr: Expr[TableQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] = {
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    '{ AggregateBuilder.sum($queryExpr, ${ Expr(fieldName) }) }
  }

  /** SUM on FilteredQuery */
  def sumFilteredImpl[T: Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] = {
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    '{ AggregateBuilder.sum($queryExpr, ${ Expr(fieldName) }) }
  }

  /** SUM on GroupedQuery */
  def sumGroupedImpl[T: Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[BigDecimal])]] = {
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    '{ AggregateBuilder.sum($queryExpr, ${ Expr(fieldName) }) }
  }

  // ========== AVG ==========

  /** AVG on TableQuery */
  def avgTableImpl[T: Type, R: Type](
    queryExpr: Expr[TableQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] = {
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    '{ AggregateBuilder.avg($queryExpr, ${ Expr(fieldName) }) }
  }

  /** AVG on FilteredQuery */
  def avgFilteredImpl[T: Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] = {
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    '{ AggregateBuilder.avg($queryExpr, ${ Expr(fieldName) }) }
  }

  /** AVG on GroupedQuery */
  def avgGroupedImpl[T: Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[BigDecimal])]] = {
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    '{ AggregateBuilder.avg($queryExpr, ${ Expr(fieldName) }) }
  }

  // ========== MIN ==========

  /** MIN on TableQuery */
  def minTableImpl[T: Type, R: Type](
    queryExpr: Expr[TableQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }
    '{ AggregateBuilder.min($queryExpr, ${ Expr(fieldName) }, $decoder) }
  }

  /** MIN on FilteredQuery */
  def minFilteredImpl[T: Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }
    '{ AggregateBuilder.min($queryExpr, ${ Expr(fieldName) }, $decoder) }
  }

  /** MIN on GroupedQuery */
  def minGroupedImpl[T: Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[R])]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }
    '{ AggregateBuilder.min($queryExpr, ${ Expr(fieldName) }, $decoder) }
  }

  // ========== MAX ==========

  /** MAX on TableQuery */
  def maxTableImpl[T: Type, R: Type](
    queryExpr: Expr[TableQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }
    '{ AggregateBuilder.max($queryExpr, ${ Expr(fieldName) }, $decoder) }
  }

  /** MAX on FilteredQuery */
  def maxFilteredImpl[T: Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }
    '{ AggregateBuilder.max($queryExpr, ${ Expr(fieldName) }, $decoder) }
  }

  /** MAX on GroupedQuery */
  def maxGroupedImpl[T: Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[R])]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }
    '{ AggregateBuilder.max($queryExpr, ${ Expr(fieldName) }, $decoder) }
  }
}
