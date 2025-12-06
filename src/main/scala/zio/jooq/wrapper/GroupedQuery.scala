package zio.jooq.wrapper

import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect, Condition}
import org.jooq.impl.DSL
import zio.*
import javax.sql.DataSource
import java.sql.SQLException
import scala.jdk.CollectionConverters.*
import zio.jooq.codec.Decoder

/** Grouped Query Wrapper - represents a GROUP BY query */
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

  /** Execute grouped COUNT(*) - returns List[(K, Long)] */
  def count: ZIO[DataSource, SQLException, List[(K, Long)]] =
    executeGroupedAggregate[Long](DSL.count().as("cnt"))

  /** Execute grouped SUM - returns List[(K, R)] */
  def sum[R](fieldName: String)(using decoder: Decoder[R]): ZIO[DataSource, SQLException, List[(K, R)]] =
    executeGroupedAggregate[R](DSL.field(s"SUM($fieldName)", classOf[java.math.BigDecimal]).as("agg"))

  /** Execute grouped AVG - returns List[(K, BigDecimal)] */
  def avg(fieldName: String): ZIO[DataSource, SQLException, List[(K, BigDecimal)]] =
    executeGroupedAggregate[BigDecimal](DSL.field(s"AVG($fieldName)", classOf[java.math.BigDecimal]).as("agg"))

  /** Execute grouped MIN - returns List[(K, R)] */
  def min[R](fieldName: String)(using decoder: Decoder[R]): ZIO[DataSource, SQLException, List[(K, R)]] =
    executeGroupedAggregate[R](DSL.min(DSL.field(DSL.name(fieldName))).as("agg"))

  /** Execute grouped MAX - returns List[(K, R)] */
  def max[R](fieldName: String)(using decoder: Decoder[R]): ZIO[DataSource, SQLException, List[(K, R)]] =
    executeGroupedAggregate[R](DSL.max(DSL.field(DSL.name(fieldName))).as("agg"))

  /** Internal: Execute grouped aggregate query */
  private def executeGroupedAggregate[R](aggField: org.jooq.Field[?])(using resultDecoder: Decoder[R]): ZIO[DataSource, SQLException, List[(K, R)]] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          val dsl = DSL.using(conn, dialect)
          val table = DSL.table(DSL.name(tableName))
          val groupByFields = groupFields.map(n => DSL.field(DSL.name(n)))

          // Build select: groupFields + aggField
          val selectFields = groupByFields :+ aggField

          // Build query with optional WHERE and GROUP BY
          val baseSelect = dsl.select(selectFields*).from(table)
          val withWhere: org.jooq.SelectConditionStep[Record] = whereCondition match {
            case Some(cond) => baseSelect.where(cond(dsl))
            case None => baseSelect.where(DSL.trueCondition())
          }

          // Add GROUP BY using the SelectConditionStep
          val withGroupBy = withWhere.groupBy(groupByFields*)

          // Add optional HAVING
          val finalQuery = havingCondition match {
            case Some(cond) => withGroupBy.having(cond(dsl))
            case None => withGroupBy
          }

          val result = finalQuery.fetch()
          result.asScala.toList.map { r =>
            val key = keyDecoder.decode(r, 0)
            val value = resultDecoder.decode(r, groupFields.size)
            (key, value)
          }
        } finally {
          conn.close()
        }
      }.refineToOrDie[SQLException]
    }

  /** Get SQL string */
  def sql(aggField: String): String = {
    val dsl = DSL.using(dialect)
    val table = DSL.table(DSL.name(tableName))
    val groupByFields = groupFields.map(n => DSL.field(DSL.name(n)))
    val agg = DSL.field(aggField)
    val selectFields = groupByFields :+ agg

    val baseSelect = dsl.select(selectFields*).from(table)
    val withWhere: org.jooq.SelectConditionStep[Record] = whereCondition match {
      case Some(cond) => baseSelect.where(cond(dsl))
      case None => baseSelect.where(DSL.trueCondition())
    }
    val withGroupBy = withWhere.groupBy(groupByFields*)
    val finalQuery = havingCondition match {
      case Some(cond) => withGroupBy.having(cond(dsl))
      case None => withGroupBy
    }
    finalQuery.getSQL
  }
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
