package zio.jooq.`macro`

import scala.quoted.*
import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect, Field, Condition}
import org.jooq.impl.DSL
import zio.jooq.dsl.Query
import zio.jooq.query.*
import zio.jooq.action.*
import zio.jooq.codec.{Decoder, Encoder}
import zio.jooq.annotation.{table, column, autoIncrement}
import zio.jooq.dsl.SortNulls

/** Macro implementations for Query Step types */
object QueryStepMacro {

  // ========== Schema Reading Utilities ==========

  private case class TableSchemaInfo(tableName: String, columns: List[ColumnSchemaInfo]) {
    def columnNames: List[String] = columns.map(_.dbName)
  }
  private case class ColumnSchemaInfo(scalaName: String, dbName: String, isAutoIncrement: Boolean = false)

  private def readSchema[T: Type](using Quotes): TableSchemaInfo = {
    import quotes.reflect.*

    val sym = TypeRepr.of[T].typeSymbol

    if !sym.flags.is(Flags.Case) then
      report.errorAndAbort(s"${sym.name} must be a case class")

    val tableName = sym.annotations.collectFirst {
      case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
        if tpt.tpe =:= TypeRepr.of[table] => name
    }.getOrElse(toSnakeCase(sym.name))

    val constructorParams = sym.primaryConstructor.paramSymss.flatten

    val columns = constructorParams.map { param =>
      val colName = param.annotations.collectFirst {
        case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
          if tpt.tpe =:= TypeRepr.of[column] => name
      }.getOrElse(toSnakeCase(param.name))

      val isAutoInc = param.annotations.exists { ann =>
        ann.tpe =:= TypeRepr.of[autoIncrement]
      }

      ColumnSchemaInfo(param.name, colName, isAutoInc)
    }

    TableSchemaInfo(tableName, columns)
  }

  private def toSnakeCase(name: String): String =
    name.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase

  // ========== TableQuery Creation ==========

  /** Implement query[T] - generates TableQuery[T] */
  def queryImpl[T <: Product: Type](queryExpr: Expr[Query])(using Quotes): Expr[TableQuery[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    val columnNames = schema.columns.map(_.dbName)

    val decoder = Expr.summon[Decoder[T]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[T]}")
    }

    '{
      TableQuery[T](
        ${ Expr(tableName) },
        ${ Expr.ofList(columnNames.map(Expr(_))) },
        $decoder,
        $queryExpr.dialect
      )
    }
  }

  // ========== Filter Implementation ==========

  /** Implement filter on TableQuery - returns FilteredQuery */
  def filterTableImpl[T: Type](
    queryExpr: Expr[TableQuery[T]],
    predicateExpr: Expr[T => Boolean]
  )(using Quotes): Expr[FilteredQuery[T]] = {
    import quotes.reflect.*

    val conditionBuilder = parseCondition[T](predicateExpr)

    '{
      val q = $queryExpr
      val tableName = q.getTableName
      val columns = q.getColumns
      val decoder = q.getDecoder
      val dialect = q.getDialect

      val condBuilder = $conditionBuilder

      val newQueryBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(tableName))
        val fields = columns.map(n => DSL.field(DSL.name(n)))
        dsl.select(fields*).from(tbl).where(condBuilder(dsl)).asInstanceOf[ResultQuery[Record]]
      }

      FilteredQuery[T](tableName, columns, newQueryBuilder, condBuilder, decoder, dialect)
    }
  }

  // ========== Map Implementation ==========

  /** Implement map on TableQuery - returns MappedQuery */
  def mapTableImpl[T: Type, R: Type](
    queryExpr: Expr[TableQuery[T]],
    projectionExpr: Expr[T => R]
  )(using Quotes): Expr[MappedQuery[R]] = {
    import quotes.reflect.*

    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }

    val (fieldsBuilder, fieldNames) = parseProjection[T, R](projectionExpr)
    val fieldNamesExpr = Expr(fieldNames)

    '{
      val q = $queryExpr
      val tableName = q.getTableName
      val dialect = q.getDialect
      val selectedColumns = $fieldNamesExpr

      val newQueryBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(tableName))
        val selectedFields = $fieldsBuilder(dsl)
        dsl.select(selectedFields*).from(tbl).asInstanceOf[ResultQuery[Record]]
      }

      MappedQuery[R](tableName, selectedColumns, None, newQueryBuilder, $decoder, dialect)
    }
  }

  /** Implement map on FilteredQuery - returns MappedQuery */
  def mapFilteredImpl[T: Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    projectionExpr: Expr[T => R]
  )(using Quotes): Expr[MappedQuery[R]] = {
    import quotes.reflect.*

    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }

    val (fieldsBuilder, fieldNames) = parseProjection[T, R](projectionExpr)
    val fieldNamesExpr = Expr(fieldNames)

    '{
      val q = $queryExpr
      val tableName = q.getTableName
      val condition = q.getCondition
      val dialect = q.getDialect
      val selectedColumns = $fieldNamesExpr

      val newQueryBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(tableName))
        val selectedFields = $fieldsBuilder(dsl)
        dsl.select(selectedFields*).from(tbl).where(condition(dsl)).asInstanceOf[ResultQuery[Record]]
      }

      MappedQuery[R](tableName, selectedColumns, Some(condition), newQueryBuilder, $decoder, dialect)
    }
  }

  // ========== SortBy Implementation ==========

  /** Implement sortBy on TableQuery - returns SortedQuery */
  def sortByTableImpl[T: Type, R: Type](
    queryExpr: Expr[TableQuery[T]],
    orderExpr: Expr[T => R],
    descExpr: Expr[Boolean],
    nullsExpr: Expr[SortNulls]
  )(using Quotes): Expr[SortedQuery[T]] = {
    import quotes.reflect.*

    val fieldName = extractFieldName[T, R](orderExpr)

    '{
      val q = $queryExpr
      val originalBuilder = q.getQueryBuilder
      val decoder = q.getDecoder
      val dialect = q.getDialect
      val desc = $descExpr
      val nulls = $nullsExpr

      val newBuilder = (dsl: DSLContext) => {
        val baseQuery = originalBuilder(dsl)
        baseQuery match {
          case selectQuery: org.jooq.SelectOrderByStep[?] =>
            val field = DSL.field(DSL.name(${ Expr(fieldName) }))
            val sortField = if (desc) field.desc() else field.asc()
            val finalSort = nulls match {
              case SortNulls.NullsFirst => sortField.nullsFirst()
              case SortNulls.NullsLast => sortField.nullsLast()
              case SortNulls.Default => sortField
            }
            selectQuery.orderBy(finalSort).asInstanceOf[ResultQuery[Record]]
          case _ => baseQuery
        }
      }

      SortedQuery[T](newBuilder, decoder, dialect)
    }
  }

  /** Implement sortBy on FilteredQuery - returns SortedQuery */
  def sortByFilteredImpl[T: Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    orderExpr: Expr[T => R],
    descExpr: Expr[Boolean],
    nullsExpr: Expr[SortNulls]
  )(using Quotes): Expr[SortedQuery[T]] = {
    import quotes.reflect.*

    val fieldName = extractFieldName[T, R](orderExpr)

    '{
      val q = $queryExpr
      val originalBuilder = q.getQueryBuilder
      val decoder = q.getDecoder
      val dialect = q.getDialect
      val desc = $descExpr
      val nulls = $nullsExpr

      val newBuilder = (dsl: DSLContext) => {
        val baseQuery = originalBuilder(dsl)
        baseQuery match {
          case selectQuery: org.jooq.SelectOrderByStep[?] =>
            val field = DSL.field(DSL.name(${ Expr(fieldName) }))
            val sortField = if (desc) field.desc() else field.asc()
            val finalSort = nulls match {
              case SortNulls.NullsFirst => sortField.nullsFirst()
              case SortNulls.NullsLast => sortField.nullsLast()
              case SortNulls.Default => sortField
            }
            selectQuery.orderBy(finalSort).asInstanceOf[ResultQuery[Record]]
          case _ => baseQuery
        }
      }

      SortedQuery[T](newBuilder, decoder, dialect)
    }
  }

  /** Implement sortBy on MappedQuery - returns SortedQuery */
  def sortByMappedImpl[R: Type, S: Type](
    queryExpr: Expr[MappedQuery[R]],
    orderExpr: Expr[R => S],
    descExpr: Expr[Boolean],
    nullsExpr: Expr[SortNulls]
  )(using Quotes): Expr[SortedQuery[R]] = {
    import quotes.reflect.*

    val fieldName = extractFieldName[R, S](orderExpr)

    '{
      val q = $queryExpr
      val originalBuilder = q.getQueryBuilder
      val decoder = q.getDecoder
      val dialect = q.getDialect
      val desc = $descExpr
      val nulls = $nullsExpr

      val newBuilder = (dsl: DSLContext) => {
        val baseQuery = originalBuilder(dsl)
        baseQuery match {
          case selectQuery: org.jooq.SelectOrderByStep[?] =>
            val field = DSL.field(DSL.name(${ Expr(fieldName) }))
            val sortField = if (desc) field.desc() else field.asc()
            val finalSort = nulls match {
              case SortNulls.NullsFirst => sortField.nullsFirst()
              case SortNulls.NullsLast => sortField.nullsLast()
              case SortNulls.Default => sortField
            }
            selectQuery.orderBy(finalSort).asInstanceOf[ResultQuery[Record]]
          case _ => baseQuery
        }
      }

      SortedQuery[R](newBuilder, decoder, dialect)
    }
  }

  /** Implement sortBy on DistinctQuery - returns SortedQuery */
  def sortByDistinctImpl[T: Type, R: Type](
    queryExpr: Expr[DistinctQuery[T]],
    orderExpr: Expr[T => R],
    descExpr: Expr[Boolean],
    nullsExpr: Expr[SortNulls]
  )(using Quotes): Expr[SortedQuery[T]] = {
    import quotes.reflect.*

    val fieldName = extractFieldName[T, R](orderExpr)

    '{
      val q = $queryExpr
      val originalBuilder = q.getQueryBuilder
      val decoder = q.getDecoder
      val dialect = q.getDialect
      val desc = $descExpr
      val nulls = $nullsExpr

      val newBuilder = (dsl: DSLContext) => {
        val baseQuery = originalBuilder(dsl)
        baseQuery match {
          case selectQuery: org.jooq.SelectOrderByStep[?] =>
            val field = DSL.field(DSL.name(${ Expr(fieldName) }))
            val sortField = if (desc) field.desc() else field.asc()
            val finalSort = nulls match {
              case SortNulls.NullsFirst => sortField.nullsFirst()
              case SortNulls.NullsLast => sortField.nullsLast()
              case SortNulls.Default => sortField
            }
            selectQuery.orderBy(finalSort).asInstanceOf[ResultQuery[Record]]
          case _ => baseQuery
        }
      }

      SortedQuery[T](newBuilder, decoder, dialect)
    }
  }

  // ========== Aggregate Implementations ==========

  // Compile-time helper: Long decoder Expr
  private def longDecoderExpr(using Quotes): Expr[Decoder[Long]] = '{
    new Decoder[Long] {
      def decode(record: org.jooq.Record, index: Int): Long =
        record.get(index, classOf[java.lang.Long]).longValue()
    }
  }

  // Compile-time helper: BigDecimal decoder Expr
  private def bigDecimalDecoderExpr(using Quotes): Expr[Decoder[BigDecimal]] = '{
    new Decoder[BigDecimal] {
      def decode(record: org.jooq.Record, index: Int): BigDecimal =
        Option(record.get(index, classOf[java.math.BigDecimal])).map(BigDecimal(_)).getOrElse(BigDecimal(0))
    }
  }

  // Compile-time helper: Option[BigDecimal] decoder Expr
  private def optionBigDecimalDecoderExpr(using Quotes): Expr[Decoder[Option[BigDecimal]]] = '{
    new Decoder[Option[BigDecimal]] {
      def decode(record: org.jooq.Record, index: Int): Option[BigDecimal] =
        Option(record.get(index, classOf[java.math.BigDecimal])).map(BigDecimal(_))
    }
  }

  // Aggregate type enumeration for compile-time dispatch
  private enum AggregateOp:
    case Count
    case Sum(fieldName: String)
    case Avg(fieldName: String)
    case Min(fieldName: String)
    case Max(fieldName: String)

  // Unified aggregate query builder for TableQuery (no condition)
  private def buildTableAggregate[T: Type, R: Type](
    queryExpr: Expr[TableQuery[T]],
    op: AggregateOp,
    decoderExpr: Expr[Decoder[R]]
  )(using Quotes): Expr[AggregateQuery[R]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val tableName = schema.tableName

    op match {
      case AggregateOp.Count =>
        '{
          val q = $queryExpr
          val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
            val table = DSL.table(DSL.name(${ Expr(tableName) }))
            dsl.selectCount().from(table).asInstanceOf[ResultQuery[Record]]
          }
          AggregateQuery[R](queryBuilder, $decoderExpr, q.getDialect)
        }
      case AggregateOp.Sum(fieldName) =>
        '{
          val q = $queryExpr
          val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
            val table = DSL.table(DSL.name(${ Expr(tableName) }))
            val field = DSL.field(DSL.name(${ Expr(fieldName) }), classOf[java.math.BigDecimal])
            val aggExpr = DSL.sum(field)
            dsl.select(aggExpr).from(table).asInstanceOf[ResultQuery[Record]]
          }
          AggregateQuery[R](queryBuilder, $decoderExpr, q.getDialect)
        }
      case AggregateOp.Avg(fieldName) =>
        '{
          val q = $queryExpr
          val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
            val table = DSL.table(DSL.name(${ Expr(tableName) }))
            val field = DSL.field(DSL.name(${ Expr(fieldName) }), classOf[java.math.BigDecimal])
            val aggExpr = DSL.avg(field)
            dsl.select(aggExpr).from(table).asInstanceOf[ResultQuery[Record]]
          }
          AggregateQuery[R](queryBuilder, $decoderExpr, q.getDialect)
        }
      case AggregateOp.Min(fieldName) =>
        '{
          val q = $queryExpr
          val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
            val table = DSL.table(DSL.name(${ Expr(tableName) }))
            val field = DSL.field(DSL.name(${ Expr(fieldName) }))
            dsl.select(DSL.min(field)).from(table).asInstanceOf[ResultQuery[Record]]
          }
          AggregateQuery[R](queryBuilder, $decoderExpr, q.getDialect)
        }
      case AggregateOp.Max(fieldName) =>
        '{
          val q = $queryExpr
          val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
            val table = DSL.table(DSL.name(${ Expr(tableName) }))
            val field = DSL.field(DSL.name(${ Expr(fieldName) }))
            dsl.select(DSL.max(field)).from(table).asInstanceOf[ResultQuery[Record]]
          }
          AggregateQuery[R](queryBuilder, $decoderExpr, q.getDialect)
        }
    }
  }

  // Unified aggregate query builder for FilteredQuery (with condition)
  private def buildFilteredAggregate[T: Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    op: AggregateOp,
    decoderExpr: Expr[Decoder[R]]
  )(using Quotes): Expr[AggregateQuery[R]] = {
    import quotes.reflect.*

    op match {
      case AggregateOp.Count =>
        '{
          val q = $queryExpr
          val tableName = q.getTableName
          val condition = q.getCondition
          val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
            val table = DSL.table(DSL.name(tableName))
            dsl.selectCount().from(table).where(condition(dsl)).asInstanceOf[ResultQuery[Record]]
          }
          AggregateQuery[R](queryBuilder, $decoderExpr, q.getDialect)
        }
      case AggregateOp.Sum(fieldName) =>
        '{
          val q = $queryExpr
          val tableName = q.getTableName
          val condition = q.getCondition
          val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
            val table = DSL.table(DSL.name(tableName))
            val field = DSL.field(DSL.name(${ Expr(fieldName) }), classOf[java.math.BigDecimal])
            val aggExpr = DSL.sum(field)
            dsl.select(aggExpr).from(table).where(condition(dsl)).asInstanceOf[ResultQuery[Record]]
          }
          AggregateQuery[R](queryBuilder, $decoderExpr, q.getDialect)
        }
      case AggregateOp.Avg(fieldName) =>
        '{
          val q = $queryExpr
          val tableName = q.getTableName
          val condition = q.getCondition
          val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
            val table = DSL.table(DSL.name(tableName))
            val field = DSL.field(DSL.name(${ Expr(fieldName) }), classOf[java.math.BigDecimal])
            val aggExpr = DSL.avg(field)
            dsl.select(aggExpr).from(table).where(condition(dsl)).asInstanceOf[ResultQuery[Record]]
          }
          AggregateQuery[R](queryBuilder, $decoderExpr, q.getDialect)
        }
      case AggregateOp.Min(fieldName) =>
        '{
          val q = $queryExpr
          val tableName = q.getTableName
          val condition = q.getCondition
          val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
            val table = DSL.table(DSL.name(tableName))
            val field = DSL.field(DSL.name(${ Expr(fieldName) }))
            dsl.select(DSL.min(field)).from(table).where(condition(dsl)).asInstanceOf[ResultQuery[Record]]
          }
          AggregateQuery[R](queryBuilder, $decoderExpr, q.getDialect)
        }
      case AggregateOp.Max(fieldName) =>
        '{
          val q = $queryExpr
          val tableName = q.getTableName
          val condition = q.getCondition
          val queryBuilder: DSLContext => ResultQuery[Record] = { dsl =>
            val table = DSL.table(DSL.name(tableName))
            val field = DSL.field(DSL.name(${ Expr(fieldName) }))
            dsl.select(DSL.max(field)).from(table).where(condition(dsl)).asInstanceOf[ResultQuery[Record]]
          }
          AggregateQuery[R](queryBuilder, $decoderExpr, q.getDialect)
        }
    }
  }

  /** Implement count on TableQuery */
  def countTableImpl[T: Type](queryExpr: Expr[TableQuery[T]])(using Quotes): Expr[AggregateQuery[Long]] =
    buildTableAggregate[T, Long](queryExpr, AggregateOp.Count, longDecoderExpr)

  /** Implement count on FilteredQuery */
  def countFilteredImpl[T: Type](queryExpr: Expr[FilteredQuery[T]])(using Quotes): Expr[AggregateQuery[Long]] =
    buildFilteredAggregate[T, Long](queryExpr, AggregateOp.Count, longDecoderExpr)

  /** Implement sum on TableQuery */
  def sumTableImpl[T: Type, R: Type](queryExpr: Expr[TableQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] =
    buildTableAggregate[T, Option[BigDecimal]](queryExpr, AggregateOp.Sum(extractFieldName[T, R](fieldExpr)), optionBigDecimalDecoderExpr)

  /** Implement sum on FilteredQuery */
  def sumFilteredImpl[T: Type, R: Type](queryExpr: Expr[FilteredQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] =
    buildFilteredAggregate[T, Option[BigDecimal]](queryExpr, AggregateOp.Sum(extractFieldName[T, R](fieldExpr)), optionBigDecimalDecoderExpr)

  /** Implement avg on TableQuery */
  def avgTableImpl[T: Type, R: Type](queryExpr: Expr[TableQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] =
    buildTableAggregate[T, Option[BigDecimal]](queryExpr, AggregateOp.Avg(extractFieldName[T, R](fieldExpr)), optionBigDecimalDecoderExpr)

  /** Implement avg on FilteredQuery */
  def avgFilteredImpl[T: Type, R: Type](queryExpr: Expr[FilteredQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] =
    buildFilteredAggregate[T, Option[BigDecimal]](queryExpr, AggregateOp.Avg(extractFieldName[T, R](fieldExpr)), optionBigDecimalDecoderExpr)

  /** Implement min on TableQuery */
  def minTableImpl[T: Type, R: Type](queryExpr: Expr[TableQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val decoder = Expr.summon[Decoder[R]].getOrElse(report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}"))
    // Create Option decoder from base decoder
    val optionDecoder = '{
      new Decoder[Option[R]] {
        def decode(record: org.jooq.Record, index: Int): Option[R] = {
          val v = record.getValue(index)
          if v == null then None else Some($decoder.decode(record, index))
        }
        override def arity: Int = $decoder.arity
      }
    }
    buildTableAggregate[T, Option[R]](queryExpr, AggregateOp.Min(extractFieldName[T, R](fieldExpr)), optionDecoder)
  }

  /** Implement min on FilteredQuery */
  def minFilteredImpl[T: Type, R: Type](queryExpr: Expr[FilteredQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val decoder = Expr.summon[Decoder[R]].getOrElse(report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}"))
    // Create Option decoder from base decoder
    val optionDecoder = '{
      new Decoder[Option[R]] {
        def decode(record: org.jooq.Record, index: Int): Option[R] = {
          val v = record.getValue(index)
          if v == null then None else Some($decoder.decode(record, index))
        }
        override def arity: Int = $decoder.arity
      }
    }
    buildFilteredAggregate[T, Option[R]](queryExpr, AggregateOp.Min(extractFieldName[T, R](fieldExpr)), optionDecoder)
  }

  /** Implement max on TableQuery */
  def maxTableImpl[T: Type, R: Type](queryExpr: Expr[TableQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val decoder = Expr.summon[Decoder[R]].getOrElse(report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}"))
    // Create Option decoder from base decoder
    val optionDecoder = '{
      new Decoder[Option[R]] {
        def decode(record: org.jooq.Record, index: Int): Option[R] = {
          val v = record.getValue(index)
          if v == null then None else Some($decoder.decode(record, index))
        }
        override def arity: Int = $decoder.arity
      }
    }
    buildTableAggregate[T, Option[R]](queryExpr, AggregateOp.Max(extractFieldName[T, R](fieldExpr)), optionDecoder)
  }

  /** Implement max on FilteredQuery */
  def maxFilteredImpl[T: Type, R: Type](queryExpr: Expr[FilteredQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val decoder = Expr.summon[Decoder[R]].getOrElse(report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}"))
    // Create Option decoder from base decoder
    val optionDecoder = '{
      new Decoder[Option[R]] {
        def decode(record: org.jooq.Record, index: Int): Option[R] = {
          val v = record.getValue(index)
          if v == null then None else Some($decoder.decode(record, index))
        }
        override def arity: Int = $decoder.arity
      }
    }
    buildFilteredAggregate[T, Option[R]](queryExpr, AggregateOp.Max(extractFieldName[T, R](fieldExpr)), optionDecoder)
  }

  // ========== GroupBy Implementation ==========

  /** Implement groupBy on TableQuery */
  def groupByTableImpl[T: Type, K: Type](
    queryExpr: Expr[TableQuery[T]],
    keyExpr: Expr[T => K]
  )(using Quotes): Expr[zio.jooq.query.GroupedQuery[T, K]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, K](keyExpr)

    val keyDecoder = Expr.summon[Decoder[K]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[K]}")
    }

    '{
      import zio.jooq.query.GroupedQuery
      val q = $queryExpr
      GroupedQuery[T, K](
        ${ Expr(schema.tableName) },
        List(${ Expr(fieldName) }),
        None,
        q.getDialect,
        $keyDecoder
      )
    }
  }

  /** Implement groupBy on FilteredQuery */
  def groupByFilteredImpl[T: Type, K: Type](
    queryExpr: Expr[FilteredQuery[T]],
    keyExpr: Expr[T => K]
  )(using Quotes): Expr[zio.jooq.query.GroupedQuery[T, K]] = {
    import quotes.reflect.*

    val fieldName = extractFieldName[T, K](keyExpr)

    val keyDecoder = Expr.summon[Decoder[K]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[K]}")
    }

    '{
      import zio.jooq.query.GroupedQuery
      val q = $queryExpr
      GroupedQuery[T, K](
        q.getTableName,
        List(${ Expr(fieldName) }),
        Some(q.getCondition),
        q.getDialect,
        $keyDecoder
      )
    }
  }

  // ========== Action Implementations ==========

  /** Implement insert on TableQuery */
  def insertTableImpl[T <: Product: Type](
    queryExpr: Expr[TableQuery[T]],
    valueExpr: Expr[T]
  )(using Quotes): Expr[InsertAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    val columns = schema.columns.filterNot(_.isAutoIncrement)

    '{
      import org.jooq.{Query => JooqBaseQuery}

      val q = $queryExpr
      val value = $valueExpr

      val fieldsAndValues: List[(String, Any)] = ${
        val allColumns = schema.columns
        val assignments: List[Expr[(String, Any)]] = columns.map { col =>
          val dbName = col.dbName
          val idx = allColumns.indexWhere(_.scalaName == col.scalaName)
          val fieldSym = TypeRepr.of[T].typeSymbol.caseFields(idx)
          val fieldType = fieldSym.tree match {
            case vd: ValDef => vd.tpt.tpe
            case _ => report.errorAndAbort(s"Cannot get field type")
          }
          fieldType.asType match {
            case '[ft] =>
              val encoder = Expr.summon[Encoder[ft]].getOrElse {
                report.errorAndAbort(s"No Encoder for ${fieldType.show}")
              }
              '{
                (${ Expr(dbName) }, $encoder.encode(${ Select('{ value }.asTerm, fieldSym).asExprOf[ft] }))
              }
          }
        }
        Expr.ofList(assignments)
      }

      def buildInsertQuery(dsl: DSLContext): org.jooq.InsertSetMoreStep[org.jooq.Record] = {
        val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
        var insertQuery: org.jooq.InsertSetMoreStep[org.jooq.Record] = null
        fieldsAndValues.foreach { case (fieldName, fieldValue) =>
          val field: Field[Object] = DSL.field(DSL.name(fieldName))
          if (insertQuery == null) {
            insertQuery = dsl.insertInto(tbl).set[Object](field, fieldValue.asInstanceOf[Object])
          } else {
            insertQuery = insertQuery.set[Object](field, fieldValue.asInstanceOf[Object])
          }
        }
        insertQuery
      }

      val actionBuilder = (dsl: DSLContext) => buildInsertQuery(dsl).asInstanceOf[JooqBaseQuery]
      val returningBuilder = (dsl: DSLContext) => buildInsertQuery(dsl).asInstanceOf[org.jooq.InsertReturningStep[org.jooq.Record]]

      InsertAction.withReturning[T](actionBuilder, returningBuilder, q.getDialect, ${ Expr(tableName) })
    }
  }

  /** Implement insertAll on TableQuery */
  def insertAllTableImpl[T <: Product: Type](
    queryExpr: Expr[TableQuery[T]],
    valuesExpr: Expr[Iterable[T]]
  )(using Quotes): Expr[InsertAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    val columns = schema.columns.filterNot(_.isAutoIncrement)
    val columnNames = columns.map(_.dbName)

    val fieldExtractors: List[Expr[T => Any]] = columns.map { col =>
      val fieldSym = TypeRepr.of[T].typeSymbol.caseFields.find(_.name == col.scalaName).getOrElse {
        report.errorAndAbort(s"Cannot find field ${col.scalaName}")
      }
      val fieldType = fieldSym.tree match {
        case vd: ValDef => vd.tpt.tpe
        case _ => report.errorAndAbort(s"Cannot get field type for ${col.scalaName}")
      }
      fieldType.asType match {
        case '[ft] =>
          val encoder = Expr.summon[Encoder[ft]].getOrElse {
            report.errorAndAbort(s"No Encoder for ${fieldType.show}")
          }
          '{ (v: T) => $encoder.encode(${ Select('{ v }.asTerm, fieldSym).asExprOf[ft] }) }
      }
    }

    '{
      import org.jooq.{Query => JooqBaseQuery}

      val q = $queryExpr
      val values = $valuesExpr
      val extractors: List[T => Any] = ${ Expr.ofList(fieldExtractors) }
      val colNames: List[String] = ${ Expr.ofList(columnNames.map(Expr(_))) }

      val valuesList = values.toList
      if (valuesList.isEmpty) {
        InsertAction.noOp[T](q.getDialect, ${ Expr(tableName) })
      } else {
        val actionBuilder = (dsl: DSLContext) => {
          val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
          val fields: Array[Field[Any]] = colNames.map(n => DSL.field(DSL.name(n)).asInstanceOf[Field[Any]]).toArray
          var insertQuery: org.jooq.InsertValuesStepN[org.jooq.Record] = dsl.insertInto(tbl, fields*)

          valuesList.foreach { v =>
            val rowValues: Array[Any] = extractors.map(_(v)).toArray
            insertQuery = insertQuery.values(rowValues*)
          }

          insertQuery.asInstanceOf[JooqBaseQuery]
        }
        InsertAction[T](actionBuilder, q.getDialect, ${ Expr(tableName) })
      }
    }
  }

  /** Implement update on TableQuery using copy syntax */
  def updateTableImpl[T <: Product: Type](
    queryExpr: Expr[TableQuery[T]],
    copyExpr: Expr[T => T]
  )(using Quotes): Expr[UpdateAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    val assignments = parseCopyAssignments[T](copyExpr, schema)

    if (assignments.isEmpty) {
      report.errorAndAbort("update requires at least one field assignment in copy()")
    }

    '{
      import org.jooq.{Query => JooqBaseQuery}

      val q = $queryExpr

      val actionBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
        ${
          val setExprs: List[Expr[(String, Any)]] = assignments.map { case (dbName, valueExpr) =>
            '{ (${ Expr(dbName) }, $valueExpr) }
          }

          '{
            val fieldsAndValues = ${ Expr.ofList(setExprs) }
            var updateStep: org.jooq.UpdateSetMoreStep[org.jooq.Record] = null
            fieldsAndValues.foreach { case (fieldName, fieldValue) =>
              val field: Field[Object] = DSL.field(DSL.name(fieldName))
              if (updateStep == null) {
                updateStep = dsl.update(tbl).set[Object](field, fieldValue.asInstanceOf[Object])
              } else {
                updateStep = updateStep.set[Object](field, fieldValue.asInstanceOf[Object])
              }
            }
            updateStep.asInstanceOf[JooqBaseQuery]
          }
        }
      }
      UpdateAction[T](actionBuilder, q.getDialect, ${ Expr(tableName) })
    }
  }

  /** Implement update on FilteredQuery using copy syntax */
  def updateFilteredImpl[T <: Product: Type](
    queryExpr: Expr[FilteredQuery[T]],
    copyExpr: Expr[T => T]
  )(using Quotes): Expr[UpdateAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    val assignments = parseCopyAssignments[T](copyExpr, schema)

    if (assignments.isEmpty) {
      report.errorAndAbort("update requires at least one field assignment in copy()")
    }

    '{
      import org.jooq.{Query => JooqBaseQuery}

      val q = $queryExpr
      val condition = q.getCondition

      val actionBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
        ${
          val setExprs: List[Expr[(String, Any)]] = assignments.map { case (dbName, valueExpr) =>
            '{ (${ Expr(dbName) }, $valueExpr) }
          }

          '{
            val fieldsAndValues = ${ Expr.ofList(setExprs) }
            var updateStep: org.jooq.UpdateSetMoreStep[org.jooq.Record] = null
            fieldsAndValues.foreach { case (fieldName, fieldValue) =>
              val field: Field[Object] = DSL.field(DSL.name(fieldName))
              if (updateStep == null) {
                updateStep = dsl.update(tbl).set[Object](field, fieldValue.asInstanceOf[Object])
              } else {
                updateStep = updateStep.set[Object](field, fieldValue.asInstanceOf[Object])
              }
            }
            updateStep.where(condition(dsl)).asInstanceOf[JooqBaseQuery]
          }
        }
      }
      UpdateAction[T](actionBuilder, q.getDialect, ${ Expr(tableName) })
    }
  }

  /** Implement delete on TableQuery */
  def deleteTableImpl[T <: Product: Type](queryExpr: Expr[TableQuery[T]])(using Quotes): Expr[DeleteAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName

    '{
      import org.jooq.{Query => JooqBaseQuery}

      val q = $queryExpr

      val actionBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
        dsl.deleteFrom(tbl).asInstanceOf[JooqBaseQuery]
      }
      DeleteAction[T](actionBuilder, q.getDialect, ${ Expr(tableName) })
    }
  }

  /** Implement delete on FilteredQuery */
  def deleteFilteredImpl[T <: Product: Type](queryExpr: Expr[FilteredQuery[T]])(using Quotes): Expr[DeleteAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName

    '{
      import org.jooq.{Query => JooqBaseQuery}

      val q = $queryExpr
      val condition = q.getCondition

      val actionBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
        dsl.deleteFrom(tbl).where(condition(dsl)).asInstanceOf[JooqBaseQuery]
      }
      DeleteAction[T](actionBuilder, q.getDialect, ${ Expr(tableName) })
    }
  }

  /** Implement returningGenerated on InsertAction */
  def returningImpl[T <: Product: Type, R: Type](
    actionExpr: Expr[InsertAction[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[InsertReturning[R]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)

    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }

    '{
      val a = $actionExpr
      val actionBuilder = (dsl: DSLContext) => {
        a.getInsertReturningBuilder match {
          case Some(builder) =>
            builder(dsl)
              .returningResult(DSL.field(DSL.name(${ Expr(fieldName) })))
              .asInstanceOf[ResultQuery[Record]]
          case None =>
            throw new IllegalStateException("returningGenerated can only be used with insert actions")
        }
      }
      InsertReturning[R](actionBuilder, $decoder, a.getDialect)
    }
  }

  // ========== Helper Methods ==========

  private def parseCondition[T: Type](predicateExpr: Expr[T => Boolean])(using Quotes): Expr[DSLContext => Condition] = {
    import quotes.reflect.*

    val schema = readSchema[T]

    def unwrap(term: Term): Term = term match {
      case Inlined(_, _, inner) => unwrap(inner)
      case other => other
    }

    def extractLambda(term: Term): Option[(String, Term)] = term match {
      case Block(List(DefDef(_, List(List(valDef: ValDef)), _, Some(body))), _) =>
        Some((valDef.name, body))
      case Block(_, Lambda(List(valDef: ValDef), body)) =>
        Some((valDef.name, body.asInstanceOf[Term]))
      case Lambda(List(valDef: ValDef), body) =>
        Some((valDef.name, body.asInstanceOf[Term]))
      case _ => None
    }

    val unwrapped = unwrap(predicateExpr.asTerm)
    extractLambda(unwrapped) match {
      case Some((paramName, body)) =>
        parseConditionBody(body, paramName, schema)
      case None =>
        report.errorAndAbort(s"Cannot parse predicate: ${predicateExpr.asTerm.show}")
    }
  }

  private def parseConditionBody(using Quotes)(body: quotes.reflect.Term, paramName: String, schema: TableSchemaInfo): Expr[DSLContext => Condition] = {
    import quotes.reflect.*

    body match {
      case Apply(Select(left, op), List(right)) if isComparisonOp(op) =>
        val fieldName = extractFieldFromSelect(left, paramName, schema)
        val valueExpr = extractValue(right)

        op match {
          case ">" =>
            '{ (dsl: DSLContext) => DSL.field(DSL.name(${ Expr(fieldName) })).gt($valueExpr) }
          case ">=" =>
            '{ (dsl: DSLContext) => DSL.field(DSL.name(${ Expr(fieldName) })).ge($valueExpr) }
          case "<" =>
            '{ (dsl: DSLContext) => DSL.field(DSL.name(${ Expr(fieldName) })).lt($valueExpr) }
          case "<=" =>
            '{ (dsl: DSLContext) => DSL.field(DSL.name(${ Expr(fieldName) })).le($valueExpr) }
          case "==" =>
            '{ (dsl: DSLContext) => DSL.field(DSL.name(${ Expr(fieldName) })).equal($valueExpr) }
          case "!=" =>
            '{ (dsl: DSLContext) => DSL.field(DSL.name(${ Expr(fieldName) })).notEqual($valueExpr) }
          case _ =>
            report.errorAndAbort(s"Unsupported operator: $op")
        }

      case Apply(Select(left, "equals"), List(right)) =>
        val fieldName = extractFieldFromSelect(left, paramName, schema)
        val valueExpr = extractValue(right)
        '{ (dsl: DSLContext) => DSL.field(DSL.name(${ Expr(fieldName) })).equal($valueExpr) }

      case Apply(Select(left, "&&"), List(right)) =>
        val leftCond = parseConditionBody(left, paramName, schema)
        val rightCond = parseConditionBody(right, paramName, schema)
        '{ (dsl: DSLContext) => $leftCond(dsl).and($rightCond(dsl)) }

      case Apply(Select(left, "||"), List(right)) =>
        val leftCond = parseConditionBody(left, paramName, schema)
        val rightCond = parseConditionBody(right, paramName, schema)
        '{ (dsl: DSLContext) => $leftCond(dsl).or($rightCond(dsl)) }

      case Apply(Select(inner, "unary_!"), Nil) =>
        val innerCond = parseConditionBody(inner, paramName, schema)
        '{ (dsl: DSLContext) => $innerCond(dsl).not() }

      case _ =>
        report.errorAndAbort(s"Cannot parse condition: ${body.show}")
    }
  }

  private def isComparisonOp(op: String): Boolean =
    Set(">", ">=", "<", "<=", "==", "!=").contains(op)

  private def extractFieldFromSelect(using Quotes)(term: quotes.reflect.Term, paramName: String, schema: TableSchemaInfo): String = {
    import quotes.reflect.*

    term match {
      case Select(Ident(name), fieldName) if name == paramName =>
        schema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
      case _ =>
        report.errorAndAbort(s"Cannot extract field from: ${term.show}")
    }
  }

  private def extractValue(using Quotes)(term: quotes.reflect.Term): Expr[Any] = {
    import quotes.reflect.*

    term match {
      case Literal(IntConstant(v)) => Expr(v)
      case Literal(LongConstant(v)) => Expr(v)
      case Literal(DoubleConstant(v)) => Expr(v)
      case Literal(FloatConstant(v)) => Expr(v)
      case Literal(StringConstant(v)) => Expr(v)
      case Literal(BooleanConstant(v)) => Expr(v)
      case Apply(Apply(TypeApply(Select(_, "lift"), _), List(value)), _) =>
        value.asExpr
      case Apply(TypeApply(Select(_, "lift"), _), List(value)) =>
        value.asExpr
      case _ =>
        term.asExpr
    }
  }

  private def parseProjection[T: Type, R: Type](projectionExpr: Expr[T => R])(using Quotes): (Expr[DSLContext => Seq[Field[?]]], List[String]) = {
    import quotes.reflect.*

    val schema = readSchema[T]

    def unwrap(term: Term): Term = term match {
      case Inlined(_, _, inner) => unwrap(inner)
      case other => other
    }

    def extractLambda(term: Term): Option[(String, Term)] = term match {
      case Block(List(DefDef(_, List(List(valDef: ValDef)), _, Some(body))), _) =>
        Some((valDef.name, body))
      case Block(_, Lambda(List(valDef: ValDef), body)) =>
        Some((valDef.name, body.asInstanceOf[Term]))
      case Lambda(List(valDef: ValDef), body) =>
        Some((valDef.name, body.asInstanceOf[Term]))
      case _ => None
    }

    val unwrapped = unwrap(projectionExpr.asTerm)
    extractLambda(unwrapped) match {
      case Some((paramName, body)) =>
        parseProjectionBody[R](body, paramName, schema)
      case None =>
        report.errorAndAbort(s"Cannot parse projection: ${projectionExpr.asTerm.show}")
    }
  }

  private def parseProjectionBody[R: Type](using Quotes)(body: quotes.reflect.Term, paramName: String, schema: TableSchemaInfo): (Expr[DSLContext => Seq[Field[?]]], List[String]) = {
    import quotes.reflect.*

    body match {
      case Select(Ident(name), fieldName) if name == paramName =>
        val dbName = schema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
        val expr = '{ (dsl: DSLContext) => Seq(DSL.field(DSL.name(${ Expr(dbName) }))) }
        (expr, List(dbName))

      case Apply(TypeApply(Select(_, "apply"), _), args) =>
        val fieldNames = args.map {
          case Select(Ident(name), fieldName) if name == paramName =>
            schema.columns.find(_.scalaName == fieldName)
              .map(_.dbName)
              .getOrElse(toSnakeCase(fieldName))
          case other =>
            report.errorAndAbort(s"Cannot parse tuple element: ${other.show}")
        }
        val expr = '{
          (dsl: DSLContext) => ${
            Expr.ofSeq(fieldNames.map(n => '{ DSL.field(DSL.name(${ Expr(n) })) }))
          }
        }
        (expr, fieldNames)

      case _ =>
        report.errorAndAbort(s"Cannot parse projection body: ${body.show}")
    }
  }

  private def extractFieldName[T: Type, R: Type](expr: Expr[T => R])(using Quotes): String = {
    import quotes.reflect.*

    val schema = readSchema[T]
    extractFieldName(expr, schema)
  }

  private def extractFieldName[T: Type, R: Type](expr: Expr[T => R], schema: TableSchemaInfo)(using Quotes): String = {
    import quotes.reflect.*

    def unwrap(term: Term): Term = term match {
      case Inlined(_, _, inner) => unwrap(inner)
      case other => other
    }

    def extractLambda(term: Term): Option[(String, Term)] = term match {
      case Block(List(DefDef(_, List(List(valDef: ValDef)), _, Some(body))), _) =>
        Some((valDef.name, body))
      case Block(_, Lambda(List(valDef: ValDef), body)) =>
        Some((valDef.name, body.asInstanceOf[Term]))
      case Lambda(List(valDef: ValDef), body) =>
        Some((valDef.name, body.asInstanceOf[Term]))
      case _ => None
    }

    val unwrapped = unwrap(expr.asTerm)
    extractLambda(unwrapped) match {
      case Some((paramName, body)) =>
        body match {
          case Select(Ident(name), fieldName) if name == paramName =>
            schema.columns.find(_.scalaName == fieldName)
              .map(_.dbName)
              .getOrElse(toSnakeCase(fieldName))
          case _ =>
            report.errorAndAbort(s"Cannot extract field name from: ${body.show}")
        }
      case None =>
        report.errorAndAbort(s"Cannot parse expression: ${expr.asTerm.show}")
    }
  }

  private def parseCopyAssignments[T: Type](
    expr: Expr[T => T],
    schema: TableSchemaInfo
  )(using Quotes): List[(String, Expr[Any])] = {
    import quotes.reflect.*

    def unwrap(term: Term): Term = term match {
      case Inlined(_, _, inner) => unwrap(inner)
      case other => other
    }

    def extractLambda(term: Term): Option[(String, Term)] = term match {
      case Block(List(DefDef(_, List(List(valDef: ValDef)), _, Some(body))), _) =>
        Some((valDef.name, body))
      case Block(_, Lambda(List(valDef: ValDef), body)) =>
        Some((valDef.name, body.asInstanceOf[Term]))
      case Lambda(List(valDef: ValDef), body) =>
        Some((valDef.name, body.asInstanceOf[Term]))
      case _ => None
    }

    val unwrapped = unwrap(expr.asTerm)
    extractLambda(unwrapped) match {
      case Some((paramName, body)) =>
        parseCopyBody(body, paramName, schema)
      case None =>
        report.errorAndAbort(s"Cannot parse update expression: ${expr.asTerm.show}")
    }
  }

  private def parseCopyBody(using Quotes)(
    body: quotes.reflect.Term,
    paramName: String,
    schema: TableSchemaInfo
  ): List[(String, Expr[Any])] = {
    import quotes.reflect.*

    body match {
      case Apply(Select(Ident(name), "copy"), args) if name == paramName =>
        extractNamedArgs(args, schema)

      case Apply(Apply(TypeApply(Select(Ident(name), "copy"), _), args), _) if name == paramName =>
        extractNamedArgs(args, schema)

      case Apply(Apply(Select(Ident(name), "copy"), args), _) if name == paramName =>
        extractNamedArgs(args, schema)

      case Inlined(_, _, inner) =>
        parseCopyBody(inner, paramName, schema)

      case _ =>
        report.errorAndAbort(
          s"update expects copy syntax like: u => u.copy(field = value). Got: ${body.show}"
        )
    }
  }

  private def extractNamedArgs(using Quotes)(
    args: List[quotes.reflect.Term],
    schema: TableSchemaInfo
  ): List[(String, Expr[Any])] = {
    import quotes.reflect.*

    val fieldNames = schema.columns.map(_.scalaName)

    args.zipWithIndex.flatMap { case (arg, idx) =>
      arg match {
        case NamedArg(name, value) =>
          val dbName = schema.columns.find(_.scalaName == name)
            .map(_.dbName)
            .getOrElse(toSnakeCase(name))
          Some((dbName, extractValueWithEncoder(value, schema, name)))

        case term if !isDefaultPlaceholder(term) =>
          if (idx < fieldNames.size) {
            val scalaName = fieldNames(idx)
            val dbName = schema.columns.find(_.scalaName == scalaName)
              .map(_.dbName)
              .getOrElse(toSnakeCase(scalaName))
            Some((dbName, extractValueWithEncoder(term, schema, scalaName)))
          } else {
            None
          }

        case _ => None
      }
    }
  }

  private def isDefaultPlaceholder(using Quotes)(term: quotes.reflect.Term): Boolean = {
    import quotes.reflect.*

    term match {
      case Select(_, name) if name.contains("copy$default$") => true
      case Apply(Select(_, name), _) if name.contains("copy$default$") => true
      case _ => false
    }
  }

  private def extractValueWithEncoder(using Quotes)(
    term: quotes.reflect.Term,
    schema: TableSchemaInfo,
    fieldName: String
  ): Expr[Any] = {
    import quotes.reflect.*

    term match {
      case Literal(IntConstant(v)) => '{ ${ Expr(v) }: Any }
      case Literal(LongConstant(v)) => '{ ${ Expr(v) }: Any }
      case Literal(DoubleConstant(v)) => '{ ${ Expr(v) }: Any }
      case Literal(FloatConstant(v)) => '{ ${ Expr(v) }: Any }
      case Literal(StringConstant(v)) => '{ ${ Expr(v) }: Any }
      case Literal(BooleanConstant(v)) => '{ ${ Expr(v) }: Any }

      case Apply(TypeApply(Select(_, "lift"), _), List(value)) =>
        value.asExpr

      case Apply(Apply(TypeApply(Select(_, "lift"), _), List(value)), _) =>
        value.asExpr

      case _ =>
        val tpe = term.tpe.widen
        tpe.asType match {
          case '[t] =>
            Expr.summon[Encoder[t]] match {
              case Some(encoder) => '{ $encoder.encode(${ term.asExprOf[t] }) }
              case None => term.asExpr
            }
        }
    }
  }
}
