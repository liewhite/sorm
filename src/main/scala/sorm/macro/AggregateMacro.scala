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

  // ========== COUNT (不需要字段) ==========

  /** COUNT on TableQuery */
  def countTableImpl[T <: Product : Type](queryExpr: Expr[TableQuery[T]])(using Quotes): Expr[AggregateQuery[Long]] =
    '{ AggregateBuilder.count($queryExpr) }

  /** COUNT on FilteredQuery */
  def countFilteredImpl[T <: Product : Type](queryExpr: Expr[FilteredQuery[T]])(using Quotes): Expr[AggregateQuery[Long]] =
    '{ AggregateBuilder.count($queryExpr) }

  /** COUNT on GroupedQuery - 保持原有实现，因为返回类型不同 */
  // GroupedQuery.count 已在 GroupedQuery 类中定义

  // ========== SUM ==========

  /** SUM on TableQuery */
  def sumTableImpl[T <: Product : Type, R: Type](
    queryExpr: Expr[TableQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] =
    buildFieldAggregate[TableQuery[T], T, R, AggregateQuery[Option[BigDecimal]]](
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
  def avgTableImpl[T <: Product : Type, R: Type](
    queryExpr: Expr[TableQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] =
    buildFieldAggregate[TableQuery[T], T, R, AggregateQuery[Option[BigDecimal]]](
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
  def minTableImpl[T <: Product : Type, R: Type](
    queryExpr: Expr[TableQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] =
    buildFieldAggregateWithDecoder[TableQuery[T], T, R, AggregateQuery[Option[R]]](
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
  def maxTableImpl[T <: Product : Type, R: Type](
    queryExpr: Expr[TableQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[AggregateQuery[Option[R]]] =
    buildFieldAggregateWithDecoder[TableQuery[T], T, R, AggregateQuery[Option[R]]](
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
}
