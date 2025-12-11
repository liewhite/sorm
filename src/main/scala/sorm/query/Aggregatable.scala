package sorm.query

import sorm.ast.*
import sorm.codec.Decoder
import sorm.dialect.Dialect

/** Type class: 描述 Query 类型的聚合能力
  *
  * 通过依赖类型 (type member) 统一处理:
  * - TableQuery[T, D]   -> AggregateQuery[R]
  * - FilteredQuery[T]   -> AggregateQuery[R]
  * - GroupedQuery[T, K] -> GroupedAggregateQuery[(K, R)]
  */
trait Aggregatable[Q] {
  /** 原始数据类型 */
  type Source

  /** 聚合结果容器类型 */
  type AggResult[_]

  /** 获取表名 */
  def tableName(q: Q): String

  /** 获取 WHERE 条件 */
  def whereCondition(q: Q): Option[ValueExpr]

  /** 获取 GROUP BY 信息，None 表示非分组聚合 */
  def groupByInfo(q: Q): Option[GroupByInfo]

  /** 获取 dialect */
  def dialect(q: Q): Dialect

  /** 构建聚合结果 */
  def buildResult[R](q: Q, stmt: SelectStmt, decoder: Decoder[R]): AggResult[R]
}

/** GROUP BY 相关信息 */
case class GroupByInfo(
  fields: List[String],
  keyDecoder: Decoder[?]
)

object Aggregatable {

  /** TableQuery 的聚合能力 */
  given [T <: Product, D <: Dialect]: Aggregatable[TableQuery[T, D]] with {
    type Source = T
    type AggResult[R] = AggregateQuery[R]

    def tableName(q: TableQuery[T, D]): String = q.getTableName
    def whereCondition(q: TableQuery[T, D]): Option[ValueExpr] = None
    def groupByInfo(q: TableQuery[T, D]): Option[GroupByInfo] = None
    def dialect(q: TableQuery[T, D]): Dialect = q.dialect

    def buildResult[R](q: TableQuery[T, D], stmt: SelectStmt, decoder: Decoder[R]): AggregateQuery[R] =
      AggregateQuery(stmt, decoder, q.dialect)
  }

  /** FilteredQuery 的聚合能力 */
  given [T <: Product]: Aggregatable[FilteredQuery[T]] with {
    type Source = T
    type AggResult[R] = AggregateQuery[R]

    def tableName(q: FilteredQuery[T]): String = q.getTableName
    def whereCondition(q: FilteredQuery[T]): Option[ValueExpr] = Some(q.getCondition)
    def groupByInfo(q: FilteredQuery[T]): Option[GroupByInfo] = None
    def dialect(q: FilteredQuery[T]): Dialect = q.dialect

    def buildResult[R](q: FilteredQuery[T], stmt: SelectStmt, decoder: Decoder[R]): AggregateQuery[R] =
      AggregateQuery(stmt, decoder, q.dialect)
  }

  /** GroupedQuery 的聚合能力 */
  given [T <: Product, K]: Aggregatable[GroupedQuery[T, K]] with {
    type Source = T
    type AggResult[R] = GroupedAggregateQuery[(K, R)]

    def tableName(q: GroupedQuery[T, K]): String = q.getTableName
    def whereCondition(q: GroupedQuery[T, K]): Option[ValueExpr] = q.getWhereCondition
    def groupByInfo(q: GroupedQuery[T, K]): Option[GroupByInfo] =
      Some(GroupByInfo(q.getGroupFields, q.getKeyDecoder))
    def dialect(q: GroupedQuery[T, K]): Dialect = q.dialect

    def buildResult[R](q: GroupedQuery[T, K], stmt: SelectStmt, decoder: Decoder[R]): GroupedAggregateQuery[(K, R)] = {
      val keyDecoder = q.getKeyDecoder
      val tupleDecoder = new Decoder[(K, R)] {
        def decode(rs: java.sql.ResultSet, index: Int): (K, R) = {
          val key = keyDecoder.decode(rs, index)
          val value = decoder.decode(rs, index + keyDecoder.arity)
          (key, value)
        }
        override def arity: Int = keyDecoder.arity + decoder.arity
      }
      GroupedAggregateQuery(stmt, tupleDecoder, q.dialect)
    }
  }
}
