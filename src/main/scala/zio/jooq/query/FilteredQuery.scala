package zio.jooq.query

import org.jooq.{Condition, DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

/** FilteredQuery - query with WHERE clause applied
  *
  * After .filter(), you can:
  * - map (projection)
  * - sortBy/orderBy
  * - take/drop (limit/offset)
  * - distinct
  * - groupBy
  * - count/sum/avg/min/max (aggregates)
  * - update (conditional update)
  * - delete (conditional delete)
  *
  * You cannot:
  * - filter again (already have WHERE)
  * - insert (doesn't make sense after filter)
  */
final class FilteredQuery[T](
  private[jooq] val tableName: String,
  private[jooq] val columns: List[String],
  private[jooq] val queryBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val condition: DSLContext => Condition,
  private[jooq] val decoder: Decoder[T],
  private[jooq] val dialect: SQLDialect
) extends Executable[T] {

  // ========== Executable Implementation ==========

  override def sql: String = QueryExecutor.getSQL(queryBuilder, dialect)

  override def sqlWithParams: String = QueryExecutor.getSQLWithParams(queryBuilder, dialect)

  override def execute: ZIO[DbContext, SQLException, List[T]] =
    QueryExecutor.executeQuery(queryBuilder, decoder)

  // ========== SELECT Operations ==========

  // map is implemented via macro extension

  // sortBy is implemented via macro extension

  /** Limit number of results */
  def take(n: Int): LimitedQuery[T] = {
    val newBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      queryBuilder(dsl) match {
        case selectQuery: org.jooq.SelectLimitStep[?] =>
          selectQuery.limit(n).asInstanceOf[ResultQuery[Record]]
        case other => other
      }
    }
    new LimitedQuery[T](newBuilder, decoder, dialect)
  }

  /** Skip number of results */
  def drop(n: Int): LimitedQuery[T] = {
    val newBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      queryBuilder(dsl) match {
        case selectQuery: org.jooq.SelectLimitStep[?] =>
          selectQuery.offset(n).asInstanceOf[ResultQuery[Record]]
        case other => other
      }
    }
    new LimitedQuery[T](newBuilder, decoder, dialect)
  }

  /** Select distinct rows */
  def distinct: DistinctQuery[T] = {
    val newBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      val tbl = DSL.table(DSL.name(tableName))
      val fields = columns.map(n => DSL.field(DSL.name(n)))
      val baseSelect = dsl.selectDistinct(fields*).from(tbl)
      baseSelect.where(condition(dsl)).asInstanceOf[ResultQuery[Record]]
    }
    new DistinctQuery[T](newBuilder, decoder, dialect)
  }

  // ========== Aggregate Methods ==========

  // count, sum, avg, min, max are implemented via macro extension

  // ========== Write Operations ==========

  // update, delete are implemented via macro extension

  // ========== Internal Accessors ==========

  private[jooq] def getTableName: String = tableName
  private[jooq] def getColumns: List[String] = columns
  private[jooq] def getDecoder: Decoder[T] = decoder
  private[jooq] def getDialect: SQLDialect = dialect
  private[jooq] def getCondition: DSLContext => Condition = condition
  private[jooq] def getQueryBuilder: DSLContext => ResultQuery[Record] = queryBuilder
}

object FilteredQuery {
  def apply[T](
    tableName: String,
    columns: List[String],
    queryBuilder: DSLContext => ResultQuery[Record],
    condition: DSLContext => Condition,
    decoder: Decoder[T],
    dialect: SQLDialect
  ): FilteredQuery[T] = new FilteredQuery(tableName, columns, queryBuilder, condition, decoder, dialect)
}
