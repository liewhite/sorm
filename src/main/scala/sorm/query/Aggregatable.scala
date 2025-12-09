package sorm.query

import sorm.ast.*
import sorm.codec.Decoder

/** Type class: 描述 Query 类型的聚合能力
  *
  * 通过依赖类型 (type member) 统一处理:
  * - TableQuery[T]      -> AggregateQuery[R]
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

  /** 构建聚合结果 */
  def buildResult[R](q: Q, stmt: SelectStmt, decoder: Decoder[R]): AggResult[R]
}

/** GROUP BY 相关信息 */
case class GroupByInfo(
  fields: List[String],
  keyDecoder: Decoder[?]
) {
  /** 创建 (Key, Value) tuple decoder */
  def createTupleDecoder[V](valueDecoder: Decoder[V]): Decoder[?] = {
    val kDec = keyDecoder
    new Decoder[(Any, V)] {
      def decode(rs: java.sql.ResultSet, index: Int): (Any, V) = {
        val key = kDec.decode(rs, index)
        val value = valueDecoder.decode(rs, index + kDec.arity)
        (key, value)
      }
      override def arity: Int = kDec.arity + valueDecoder.arity
    }
  }
}

object Aggregatable {

  /** TableQuery 的聚合能力 */
  given [T]: Aggregatable[TableQuery[T]] with {
    type Source = T
    type AggResult[R] = AggregateQuery[R]

    def tableName(q: TableQuery[T]): String = q.getTableName
    def whereCondition(q: TableQuery[T]): Option[ValueExpr] = None
    def groupByInfo(q: TableQuery[T]): Option[GroupByInfo] = None

    def buildResult[R](q: TableQuery[T], stmt: SelectStmt, decoder: Decoder[R]): AggregateQuery[R] =
      AggregateQuery(stmt, decoder)
  }

  /** FilteredQuery 的聚合能力 */
  given [T]: Aggregatable[FilteredQuery[T]] with {
    type Source = T
    type AggResult[R] = AggregateQuery[R]

    def tableName(q: FilteredQuery[T]): String = q.getTableName
    def whereCondition(q: FilteredQuery[T]): Option[ValueExpr] = Some(q.getCondition)
    def groupByInfo(q: FilteredQuery[T]): Option[GroupByInfo] = None

    def buildResult[R](q: FilteredQuery[T], stmt: SelectStmt, decoder: Decoder[R]): AggregateQuery[R] =
      AggregateQuery(stmt, decoder)
  }

  /** GroupedQuery 的聚合能力 */
  given [T, K]: Aggregatable[GroupedQuery[T, K]] with {
    type Source = T
    type AggResult[R] = GroupedAggregateQuery[(K, R)]

    def tableName(q: GroupedQuery[T, K]): String = q.getTableName
    def whereCondition(q: GroupedQuery[T, K]): Option[ValueExpr] = q.getWhereCondition
    def groupByInfo(q: GroupedQuery[T, K]): Option[GroupByInfo] =
      Some(GroupByInfo(q.getGroupFields, q.getKeyDecoder))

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
      GroupedAggregateQuery(stmt, tupleDecoder)
    }
  }
}
