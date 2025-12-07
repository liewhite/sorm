package zio.jooq.query

import org.jooq.{Condition, DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.jooq.codec.Decoder

/** GroupedQuery - query after .groupBy()
  *
  * After .groupBy(), you can:
  * - count, sum, avg, min, max (aggregates)
  * - having (filter on aggregates)
  *
  * You cannot:
  * - filter (should be done before groupBy)
  * - map
  * - sortBy
  * - take/drop
  * - distinct
  * - update/delete
  */
final class GroupedQuery[T, K](
  private[jooq] val tableName: String,
  private[jooq] val groupFields: List[String],
  private[jooq] val whereCondition: Option[DSLContext => Condition],
  private[jooq] val havingCondition: Option[DSLContext => Condition],
  private[jooq] val dialect: SQLDialect,
  private[jooq] val keyDecoder: Decoder[K]
) {

  /** Add HAVING clause */
  def having(condition: DSLContext => Condition): GroupedQuery[T, K] =
    new GroupedQuery(tableName, groupFields, whereCondition, Some(condition), dialect, keyDecoder)

  /** Grouped COUNT(*) - returns GroupedAggregateQuery[(K, Long)] */
  def count: GroupedAggregateQuery[(K, Long)] = {
    given Decoder[(K, Long)] = createTupleDecoder[Long]

    val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      buildAggregateQuery(dsl, DSL.count().as("cnt"))
    }
    GroupedAggregateQuery[(K, Long)](queryBuilder, summon[Decoder[(K, Long)]], dialect)
  }

  /** Grouped SUM - returns GroupedAggregateQuery[(K, BigDecimal)] */
  def sum(fieldName: String): GroupedAggregateQuery[(K, BigDecimal)] = {
    given Decoder[(K, BigDecimal)] = createTupleDecoder[BigDecimal]

    val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      val numField = DSL.field(DSL.name(fieldName), classOf[java.math.BigDecimal])
      buildAggregateQuery(dsl, DSL.sum(numField).as("agg"))
    }
    GroupedAggregateQuery[(K, BigDecimal)](queryBuilder, summon[Decoder[(K, BigDecimal)]], dialect)
  }

  /** Grouped AVG - returns GroupedAggregateQuery[(K, BigDecimal)] */
  def avg(fieldName: String): GroupedAggregateQuery[(K, BigDecimal)] = {
    given Decoder[(K, BigDecimal)] = createTupleDecoder[BigDecimal]

    val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      val numField = DSL.field(DSL.name(fieldName), classOf[java.math.BigDecimal])
      buildAggregateQuery(dsl, DSL.avg(numField).as("agg"))
    }
    GroupedAggregateQuery[(K, BigDecimal)](queryBuilder, summon[Decoder[(K, BigDecimal)]], dialect)
  }

  /** Grouped MIN - returns GroupedAggregateQuery[(K, R)] */
  def min[R](fieldName: String)(using resultDecoder: Decoder[R]): GroupedAggregateQuery[(K, R)] = {
    given Decoder[(K, R)] = createTupleDecoder[R]

    val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      buildAggregateQuery(dsl, DSL.min(DSL.field(DSL.name(fieldName))).as("agg"))
    }
    GroupedAggregateQuery[(K, R)](queryBuilder, summon[Decoder[(K, R)]], dialect)
  }

  /** Grouped MAX - returns GroupedAggregateQuery[(K, R)] */
  def max[R](fieldName: String)(using resultDecoder: Decoder[R]): GroupedAggregateQuery[(K, R)] = {
    given Decoder[(K, R)] = createTupleDecoder[R]

    val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      buildAggregateQuery(dsl, DSL.max(DSL.field(DSL.name(fieldName))).as("agg"))
    }
    GroupedAggregateQuery[(K, R)](queryBuilder, summon[Decoder[(K, R)]], dialect)
  }

  // ========== Internal Helpers ==========

  private def buildAggregateQuery(dsl: DSLContext, aggField: org.jooq.Field[?]): ResultQuery[Record] = {
    val table = DSL.table(DSL.name(tableName))
    val groupByFields = groupFields.map(n => DSL.field(DSL.name(n)))
    val selectFields = groupByFields :+ aggField

    val baseSelect = dsl.select(selectFields*).from(table)
    val withWhere = whereCondition match {
      case Some(cond) => baseSelect.where(cond(dsl))
      case None => baseSelect.where(DSL.trueCondition())
    }
    val withGroupBy = withWhere.groupBy(groupByFields*)
    val finalQuery = havingCondition match {
      case Some(cond) => withGroupBy.having(cond(dsl))
      case None => withGroupBy
    }
    finalQuery.asInstanceOf[ResultQuery[Record]]
  }

  private def createTupleDecoder[V](using vDecoder: Decoder[V]): Decoder[(K, V)] =
    new Decoder[(K, V)] {
      def decode(record: org.jooq.Record, index: Int): (K, V) = {
        val key = keyDecoder.decode(record, index)
        val value = vDecoder.decode(record, index + keyDecoder.arity)
        (key, value)
      }
      override def arity: Int = keyDecoder.arity + vDecoder.arity
    }

  // ========== Internal Accessors ==========

  private[jooq] def getTableName: String = tableName
  private[jooq] def getGroupFields: List[String] = groupFields
  private[jooq] def getWhereCondition: Option[DSLContext => Condition] = whereCondition
  private[jooq] def getDialect: SQLDialect = dialect
  private[jooq] def getKeyDecoder: Decoder[K] = keyDecoder
}

object GroupedQuery {
  def apply[T, K](
    tableName: String,
    groupFields: List[String],
    whereCondition: Option[DSLContext => Condition],
    dialect: SQLDialect,
    keyDecoder: Decoder[K]
  ): GroupedQuery[T, K] =
    new GroupedQuery(tableName, groupFields, whereCondition, None, dialect, keyDecoder)
}
