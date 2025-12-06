package zio.jooq.query

import org.jooq.{Condition, DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

/** TableQuery - base query type from query[T]
  *
  * This is the most fundamental query type, supporting all operations:
  * - filter/where
  * - map
  * - sortBy/orderBy
  * - take/drop (limit/offset)
  * - distinct
  * - groupBy
  * - count/sum/avg/min/max (aggregates)
  * - insert/insertAll
  * - update (whole table - dangerous!)
  * - delete (whole table - dangerous!)
  */
final class TableQuery[T](
  private[jooq] val tableName: String,
  private[jooq] val columns: List[String],
  private[jooq] val decoder: Decoder[T],
  private[jooq] val dialect: SQLDialect
) extends Executable[T] {

  private val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
    val tbl = DSL.table(DSL.name(tableName))
    val fields = columns.map(n => DSL.field(DSL.name(n)))
    dsl.select(fields*).from(tbl).asInstanceOf[ResultQuery[Record]]
  }

  // ========== Executable Implementation ==========

  override def sql: String = QueryExecutor.getSQL(queryBuilder, dialect)

  override def sqlWithParams: String = QueryExecutor.getSQLWithParams(queryBuilder, dialect)

  override def execute: ZIO[DbContext, SQLException, List[T]] =
    QueryExecutor.executeQuery(queryBuilder, decoder)

  // ========== SELECT Operations ==========

  /** Filter records - adds WHERE clause
    *
    * Note: This method is implemented by macro to parse the predicate.
    * The actual filtering logic is generated at compile time.
    */
  // filter is implemented via macro extension in package.scala

  /** Map to different type - projection
    *
    * Note: This method is implemented by macro to parse the projection.
    */
  // map is implemented via macro extension in package.scala

  /** Sort by field ascending */
  // sortBy is implemented via macro extension in package.scala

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
      dsl.selectDistinct(fields*).from(tbl).asInstanceOf[ResultQuery[Record]]
    }
    new DistinctQuery[T](newBuilder, decoder, dialect)
  }

  // ========== Aggregate Methods (return AggregateQuery) ==========

  // count, sum, avg, min, max are implemented via macro extension

  // ========== Write Operations ==========

  // insert, insertAll, update, delete are implemented via macro extension

  // ========== Internal Accessors ==========

  private[jooq] def getTableName: String = tableName
  private[jooq] def getColumns: List[String] = columns
  private[jooq] def getDecoder: Decoder[T] = decoder
  private[jooq] def getDialect: SQLDialect = dialect
  private[jooq] def getQueryBuilder: DSLContext => ResultQuery[Record] = queryBuilder
}

object TableQuery {
  def apply[T](
    tableName: String,
    columns: List[String],
    decoder: Decoder[T],
    dialect: SQLDialect
  ): TableQuery[T] = new TableQuery(tableName, columns, decoder, dialect)
}
