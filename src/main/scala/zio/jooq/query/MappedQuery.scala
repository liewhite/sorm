package zio.jooq.query

import org.jooq.{Condition, DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

/** MappedQuery - query after .map() projection
  *
  * After .map(), you can:
  * - sortBy/orderBy
  * - take/drop (limit/offset)
  * - distinct
  *
  * You cannot:
  * - filter (columns have changed)
  * - map again (already projected)
  * - update/delete (columns have changed)
  * - groupBy (need original columns)
  */
final class MappedQuery[R](
  private[jooq] val tableName: String,
  private[jooq] val selectedColumns: List[String],
  private[jooq] val condition: Option[DSLContext => Condition],
  private[jooq] val queryBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[R],
  private[jooq] val dialect: SQLDialect
) extends Executable[R] {

  // ========== Executable Implementation ==========

  override def sql: String = QueryExecutor.getSQL(queryBuilder, dialect)

  override def sqlWithParams: String = QueryExecutor.getSQLWithParams(queryBuilder, dialect)

  override def execute: ZIO[DbContext, SQLException, List[R]] =
    QueryExecutor.executeQuery(queryBuilder, decoder)

  // ========== SELECT Operations ==========

  // sortBy is implemented via macro extension

  /** Limit number of results */
  def take(n: Int): LimitedQuery[R] = QueryOps.withLimit(queryBuilder, n, decoder, dialect)

  /** Skip number of results */
  def drop(n: Int): LimitedQuery[R] = QueryOps.withOffset(queryBuilder, n, decoder, dialect)

  /** Select distinct rows */
  def distinct: DistinctQuery[R] = {
    val newBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      val tbl = DSL.table(DSL.name(tableName))
      val fields = selectedColumns.map(n => DSL.field(DSL.name(n)))
      val baseSelect = dsl.selectDistinct(fields*).from(tbl)
      condition match {
        case Some(cond) => baseSelect.where(cond(dsl)).asInstanceOf[ResultQuery[Record]]
        case None => baseSelect.asInstanceOf[ResultQuery[Record]]
      }
    }
    new DistinctQuery[R](newBuilder, decoder, dialect)
  }

  // ========== Internal Accessors ==========

  private[jooq] def getTableName: String = tableName
  private[jooq] def getSelectedColumns: List[String] = selectedColumns
  private[jooq] def getCondition: Option[DSLContext => Condition] = condition
  private[jooq] def getDecoder: Decoder[R] = decoder
  private[jooq] def getDialect: SQLDialect = dialect
  private[jooq] def getQueryBuilder: DSLContext => ResultQuery[Record] = queryBuilder
}

object MappedQuery {
  def apply[R](
    tableName: String,
    selectedColumns: List[String],
    condition: Option[DSLContext => Condition],
    queryBuilder: DSLContext => ResultQuery[Record],
    decoder: Decoder[R],
    dialect: SQLDialect
  ): MappedQuery[R] = new MappedQuery(tableName, selectedColumns, condition, queryBuilder, decoder, dialect)
}
