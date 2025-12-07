package zio.jooq.query

import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect}
import zio.jooq.codec.Decoder

/** Shared operations for Query types to reduce code duplication */
private[query] object QueryOps {

  /** Apply LIMIT to a query builder */
  def withLimit[T](
    queryBuilder: DSLContext => ResultQuery[Record],
    n: Int,
    decoder: Decoder[T],
    dialect: SQLDialect
  ): LimitedQuery[T] = {
    val newBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      queryBuilder(dsl) match {
        case selectQuery: org.jooq.SelectLimitStep[?] =>
          selectQuery.limit(n).asInstanceOf[ResultQuery[Record]]
        case other => other
      }
    }
    new LimitedQuery[T](newBuilder, decoder, dialect)
  }

  /** Apply OFFSET to a query builder */
  def withOffset[T](
    queryBuilder: DSLContext => ResultQuery[Record],
    n: Int,
    decoder: Decoder[T],
    dialect: SQLDialect
  ): LimitedQuery[T] = {
    val newBuilder: DSLContext => ResultQuery[Record] = { dsl =>
      queryBuilder(dsl) match {
        case selectQuery: org.jooq.SelectLimitStep[?] =>
          selectQuery.offset(n).asInstanceOf[ResultQuery[Record]]
        case other => other
      }
    }
    new LimitedQuery[T](newBuilder, decoder, dialect)
  }
}
