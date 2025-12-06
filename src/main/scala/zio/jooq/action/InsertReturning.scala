package zio.jooq.action

import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import java.sql.SQLException
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext

/** InsertReturning - INSERT with RETURNING clause
  *
  * Returns generated/returned values after insert
  */
final class InsertReturning[R](
  private[jooq] val actionBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[R],
  private[jooq] val dialect: SQLDialect
) {

  /** Get SQL string */
  def sql: String = {
    val dsl = DSL.using(dialect)
    actionBuilder(dsl).getSQL
  }

  /** Get SQL with inlined parameters */
  def sqlWithParams: String = {
    val dsl = DSL.using(dialect)
    actionBuilder(dsl).getSQL(org.jooq.conf.ParamType.INLINED)
  }

  /** Execute and return the generated value */
  def execute: ZIO[DbContext, SQLException, R] =
    ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val dsl = DSL.using(conn, ctx.dialect)
        val record = actionBuilder(dsl).fetchOne()
        decoder.decode(record, 0)
      }
    }

  /** Execute and return Option */
  def executeOption: ZIO[DbContext, SQLException, Option[R]] =
    ZIO.serviceWithZIO[DbContext] { ctx =>
      ctx.withConnection { conn =>
        val dsl = DSL.using(conn, ctx.dialect)
        val record = actionBuilder(dsl).fetchOne()
        Option(record).map(r => decoder.decode(r, 0))
      }
    }
}

object InsertReturning {
  def apply[R](
    actionBuilder: DSLContext => ResultQuery[Record],
    decoder: Decoder[R],
    dialect: SQLDialect
  ): InsertReturning[R] = new InsertReturning(actionBuilder, decoder, dialect)
}
