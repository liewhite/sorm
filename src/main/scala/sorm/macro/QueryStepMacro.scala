package sorm.`macro`

import scala.quoted.*
import sorm.ast.*
import sorm.query.*
import sorm.codec.Decoder
import sorm.annotation.{table, column, autoIncrement}
import sorm.dsl.SortNulls

/** Macro implementations for Query Step types
  *
  * Generates AST (SelectStmt) instead of jOOQ DSL code.
  */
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

  /** Implement query[T] - generates TableQuery[T] with AST */
  def queryImpl[T <: Product: Type](using Quotes): Expr[TableQuery[T]] = {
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
        $decoder
      )
    }
  }

  // ========== Filter Implementation ==========

  /** Implement filter on TableQuery - returns FilteredQuery with AST */
  def filterTableImpl[T: Type](
    queryExpr: Expr[TableQuery[T]],
    predicateExpr: Expr[T => Boolean]
  )(using Quotes): Expr[FilteredQuery[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val conditionExpr = parseConditionToAST[T](predicateExpr, schema)

    '{
      val q = $queryExpr
      FilteredQuery[T](
        q.getTableName,
        q.getColumns,
        $conditionExpr,
        q.getDecoder
      )
    }
  }

  // ========== Map Implementation ==========

  /** Implement map on TableQuery - returns MappedQuery with AST */
  def mapTableImpl[T: Type, R: Type](
    queryExpr: Expr[TableQuery[T]],
    projectionExpr: Expr[T => R]
  )(using Quotes): Expr[MappedQuery[R]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }

    val fieldNames = parseProjectionFields[T, R](projectionExpr, schema)
    val fieldNamesExpr = Expr(fieldNames)

    '{
      val q = $queryExpr
      MappedQuery[R](
        q.getTableName,
        $fieldNamesExpr,
        None,
        $decoder
      )
    }
  }

  /** Implement map on FilteredQuery - returns MappedQuery with AST */
  def mapFilteredImpl[T: Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    projectionExpr: Expr[T => R]
  )(using Quotes): Expr[MappedQuery[R]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }

    val fieldNames = parseProjectionFields[T, R](projectionExpr, schema)
    val fieldNamesExpr = Expr(fieldNames)

    '{
      val q = $queryExpr
      MappedQuery[R](
        q.getTableName,
        $fieldNamesExpr,
        Some(q.getCondition),
        $decoder
      )
    }
  }

  // ========== SortBy Implementation ==========

  /** Implement sortBy on TableQuery - returns SortedQuery with AST */
  def sortByTableImpl[T: Type, R: Type](
    queryExpr: Expr[TableQuery[T]],
    orderExpr: Expr[T => R],
    descExpr: Expr[Boolean],
    nullsExpr: Expr[SortNulls]
  )(using Quotes): Expr[SortedQuery[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](orderExpr, schema)

    '{
      val q = $queryExpr
      val desc = $descExpr
      val nulls = $nullsExpr
      val orderClause = OrderByClause(
        ColumnRef(${ Expr(fieldName) }),
        if (desc) SortDirection.Desc else SortDirection.Asc,
        nulls match {
          case SortNulls.NullsFirst => NullsHandling.NullsFirst
          case SortNulls.NullsLast => NullsHandling.NullsLast
          case SortNulls.Default => NullsHandling.Default
        }
      )
      SortedQuery[T](q.stmt.copy(orderBy = List(orderClause)), q.decoder)
    }
  }

  /** Implement sortBy on FilteredQuery - returns SortedQuery with AST */
  def sortByFilteredImpl[T: Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    orderExpr: Expr[T => R],
    descExpr: Expr[Boolean],
    nullsExpr: Expr[SortNulls]
  )(using Quotes): Expr[SortedQuery[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](orderExpr, schema)

    '{
      val q = $queryExpr
      val desc = $descExpr
      val nulls = $nullsExpr
      val orderClause = OrderByClause(
        ColumnRef(${ Expr(fieldName) }),
        if (desc) SortDirection.Desc else SortDirection.Asc,
        nulls match {
          case SortNulls.NullsFirst => NullsHandling.NullsFirst
          case SortNulls.NullsLast => NullsHandling.NullsLast
          case SortNulls.Default => NullsHandling.Default
        }
      )
      SortedQuery[T](q.stmt.copy(orderBy = List(orderClause)), q.decoder)
    }
  }

  /** Implement sortBy on MappedQuery - returns SortedQuery with AST */
  def sortByMappedImpl[R: Type, S: Type](
    queryExpr: Expr[MappedQuery[R]],
    orderExpr: Expr[R => S],
    descExpr: Expr[Boolean],
    nullsExpr: Expr[SortNulls]
  )(using Quotes): Expr[SortedQuery[R]] = {
    import quotes.reflect.*

    val fieldName = extractMappedFieldName[R, S](orderExpr)

    '{
      val q = $queryExpr
      val desc = $descExpr
      val nulls = $nullsExpr
      val orderClause = OrderByClause(
        ColumnRef(${ Expr(fieldName) }),
        if (desc) SortDirection.Desc else SortDirection.Asc,
        nulls match {
          case SortNulls.NullsFirst => NullsHandling.NullsFirst
          case SortNulls.NullsLast => NullsHandling.NullsLast
          case SortNulls.Default => NullsHandling.Default
        }
      )
      SortedQuery[R](q.stmt.copy(orderBy = List(orderClause)), q.decoder)
    }
  }

  /** Implement sortBy on DistinctQuery - returns SortedQuery with AST */
  def sortByDistinctImpl[T: Type, R: Type](
    queryExpr: Expr[DistinctQuery[T]],
    orderExpr: Expr[T => R],
    descExpr: Expr[Boolean],
    nullsExpr: Expr[SortNulls]
  )(using Quotes): Expr[SortedQuery[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](orderExpr, schema)

    '{
      val q = $queryExpr
      val desc = $descExpr
      val nulls = $nullsExpr
      val orderClause = OrderByClause(
        ColumnRef(${ Expr(fieldName) }),
        if (desc) SortDirection.Desc else SortDirection.Asc,
        nulls match {
          case SortNulls.NullsFirst => NullsHandling.NullsFirst
          case SortNulls.NullsLast => NullsHandling.NullsLast
          case SortNulls.Default => NullsHandling.Default
        }
      )
      SortedQuery[T](q.stmt.copy(orderBy = List(orderClause)), q.getDecoder)
    }
  }

  // ========== Aggregate Implementations ==========

  // JDBC-based Long decoder
  private def longDecoderExpr(using Quotes): Expr[Decoder[Long]] = '{
    new Decoder[Long] {
      def decode(rs: java.sql.ResultSet, index: Int): Long = rs.getLong(index + 1)
    }
  }

  // JDBC-based Option[BigDecimal] decoder
  private def optionBigDecimalDecoderExpr(using Quotes): Expr[Decoder[Option[BigDecimal]]] = '{
    new Decoder[Option[BigDecimal]] {
      def decode(rs: java.sql.ResultSet, index: Int): Option[BigDecimal] = {
        val v = rs.getBigDecimal(index + 1)
        if (rs.wasNull()) None else Option(v).map(BigDecimal(_))
      }
    }
  }

  // Create Option[R] decoder from R decoder
  private def createOptionDecoder[R: Type](decoder: Expr[Decoder[R]])(using Quotes): Expr[Decoder[Option[R]]] = '{
    new Decoder[Option[R]] {
      def decode(rs: java.sql.ResultSet, index: Int): Option[R] = {
        val v = rs.getObject(index + 1)
        if (v == null) None else Some($decoder.decode(rs, index))
      }
      override def arity: Int = 1
    }
  }

  /** Implement count on TableQuery */
  def countTableImpl[T: Type](queryExpr: Expr[TableQuery[T]])(using Quotes): Expr[AggregateQuery[Long]] = {
    import quotes.reflect.*
    val schema = readSchema[T]

    '{
      val q = $queryExpr
      val stmt = SelectStmt(
        columns = List(ExprColumn(Count(), Some("cnt"))),
        from = TableRef(${ Expr(schema.tableName) })
      )
      AggregateQuery[Long](stmt, ${ longDecoderExpr })
    }
  }

  /** Implement count on FilteredQuery */
  def countFilteredImpl[T: Type](queryExpr: Expr[FilteredQuery[T]])(using Quotes): Expr[AggregateQuery[Long]] = {
    '{
      val q = $queryExpr
      val stmt = SelectStmt(
        columns = List(ExprColumn(Count(), Some("cnt"))),
        from = TableRef(q.getTableName),
        where = Some(q.getCondition)
      )
      AggregateQuery[Long](stmt, ${ longDecoderExpr })
    }
  }

  /** Implement sum on TableQuery */
  def sumTableImpl[T: Type, R: Type](queryExpr: Expr[TableQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)

    '{
      val q = $queryExpr
      val stmt = SelectStmt(
        columns = List(ExprColumn(Sum(ColumnRef(${ Expr(fieldName) })), Some("agg"))),
        from = TableRef(${ Expr(schema.tableName) })
      )
      AggregateQuery[Option[BigDecimal]](stmt, ${ optionBigDecimalDecoderExpr })
    }
  }

  /** Implement sum on FilteredQuery */
  def sumFilteredImpl[T: Type, R: Type](queryExpr: Expr[FilteredQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)

    '{
      val q = $queryExpr
      val stmt = SelectStmt(
        columns = List(ExprColumn(Sum(ColumnRef(${ Expr(fieldName) })), Some("agg"))),
        from = TableRef(q.getTableName),
        where = Some(q.getCondition)
      )
      AggregateQuery[Option[BigDecimal]](stmt, ${ optionBigDecimalDecoderExpr })
    }
  }

  /** Implement avg on TableQuery */
  def avgTableImpl[T: Type, R: Type](queryExpr: Expr[TableQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)

    '{
      val q = $queryExpr
      val stmt = SelectStmt(
        columns = List(ExprColumn(Avg(ColumnRef(${ Expr(fieldName) })), Some("agg"))),
        from = TableRef(${ Expr(schema.tableName) })
      )
      AggregateQuery[Option[BigDecimal]](stmt, ${ optionBigDecimalDecoderExpr })
    }
  }

  /** Implement avg on FilteredQuery */
  def avgFilteredImpl[T: Type, R: Type](queryExpr: Expr[FilteredQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[BigDecimal]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)

    '{
      val q = $queryExpr
      val stmt = SelectStmt(
        columns = List(ExprColumn(Avg(ColumnRef(${ Expr(fieldName) })), Some("agg"))),
        from = TableRef(q.getTableName),
        where = Some(q.getCondition)
      )
      AggregateQuery[Option[BigDecimal]](stmt, ${ optionBigDecimalDecoderExpr })
    }
  }

  /** Implement min on TableQuery */
  def minTableImpl[T: Type, R: Type](queryExpr: Expr[TableQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse(report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}"))
    val optionDecoder = createOptionDecoder[R](decoder)

    '{
      val q = $queryExpr
      val stmt = SelectStmt(
        columns = List(ExprColumn(Min(ColumnRef(${ Expr(fieldName) })), Some("agg"))),
        from = TableRef(${ Expr(schema.tableName) })
      )
      AggregateQuery[Option[R]](stmt, $optionDecoder)
    }
  }

  /** Implement min on FilteredQuery */
  def minFilteredImpl[T: Type, R: Type](queryExpr: Expr[FilteredQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse(report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}"))
    val optionDecoder = createOptionDecoder[R](decoder)

    '{
      val q = $queryExpr
      val stmt = SelectStmt(
        columns = List(ExprColumn(Min(ColumnRef(${ Expr(fieldName) })), Some("agg"))),
        from = TableRef(q.getTableName),
        where = Some(q.getCondition)
      )
      AggregateQuery[Option[R]](stmt, $optionDecoder)
    }
  }

  /** Implement max on TableQuery */
  def maxTableImpl[T: Type, R: Type](queryExpr: Expr[TableQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse(report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}"))
    val optionDecoder = createOptionDecoder[R](decoder)

    '{
      val q = $queryExpr
      val stmt = SelectStmt(
        columns = List(ExprColumn(Max(ColumnRef(${ Expr(fieldName) })), Some("agg"))),
        from = TableRef(${ Expr(schema.tableName) })
      )
      AggregateQuery[Option[R]](stmt, $optionDecoder)
    }
  }

  /** Implement max on FilteredQuery */
  def maxFilteredImpl[T: Type, R: Type](queryExpr: Expr[FilteredQuery[T]], fieldExpr: Expr[T => R])(using Quotes): Expr[AggregateQuery[Option[R]]] = {
    import quotes.reflect.*
    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val decoder = Expr.summon[Decoder[R]].getOrElse(report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}"))
    val optionDecoder = createOptionDecoder[R](decoder)

    '{
      val q = $queryExpr
      val stmt = SelectStmt(
        columns = List(ExprColumn(Max(ColumnRef(${ Expr(fieldName) })), Some("agg"))),
        from = TableRef(q.getTableName),
        where = Some(q.getCondition)
      )
      AggregateQuery[Option[R]](stmt, $optionDecoder)
    }
  }

  // ========== GroupBy Implementation ==========

  /** Implement groupBy on TableQuery */
  def groupByTableImpl[T: Type, K: Type](
    queryExpr: Expr[TableQuery[T]],
    keyExpr: Expr[T => K]
  )(using Quotes): Expr[GroupedQuery[T, K]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, K](keyExpr, schema)

    val keyDecoder = Expr.summon[Decoder[K]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[K]}")
    }

    '{
      GroupedQuery[T, K](
        ${ Expr(schema.tableName) },
        List(${ Expr(fieldName) }),
        None,
        $keyDecoder
      )
    }
  }

  /** Implement groupBy on FilteredQuery */
  def groupByFilteredImpl[T: Type, K: Type](
    queryExpr: Expr[FilteredQuery[T]],
    keyExpr: Expr[T => K]
  )(using Quotes): Expr[GroupedQuery[T, K]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, K](keyExpr, schema)

    val keyDecoder = Expr.summon[Decoder[K]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[K]}")
    }

    '{
      val q = $queryExpr
      GroupedQuery[T, K](
        q.getTableName,
        List(${ Expr(fieldName) }),
        Some(q.getCondition),
        $keyDecoder
      )
    }
  }

  // ========== GroupedQuery Aggregate Implementations ==========

  /** Implement sum on GroupedQuery - type-safe version */
  def sumGroupedImpl[T: Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[BigDecimal])]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)

    '{
      val q = $queryExpr
      val groupFields = q.getGroupFields
      val groupByColumns = groupFields.map(n => ExprColumn(ColumnRef(n)))
      val stmt = SelectStmt(
        columns = groupByColumns :+ ExprColumn(Sum(ColumnRef(${ Expr(fieldName) })), Some("agg")),
        from = TableRef(q.getTableName),
        where = q.getWhereCondition,
        groupBy = groupFields.map(ColumnRef(_))
      )
      val keyDecoder = q.getKeyDecoder
      val tupleDecoder = new Decoder[(K, Option[BigDecimal])] {
        def decode(rs: java.sql.ResultSet, index: Int): (K, Option[BigDecimal]) = {
          val key = keyDecoder.decode(rs, index)
          val v = rs.getBigDecimal(index + keyDecoder.arity + 1)
          val value = if (rs.wasNull()) None else Option(v).map(BigDecimal(_))
          (key, value)
        }
        override def arity: Int = keyDecoder.arity + 1
      }
      GroupedAggregateQuery[(K, Option[BigDecimal])](stmt, tupleDecoder)
    }
  }

  /** Implement avg on GroupedQuery - type-safe version */
  def avgGroupedImpl[T: Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[BigDecimal])]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)

    '{
      val q = $queryExpr
      val groupFields = q.getGroupFields
      val groupByColumns = groupFields.map(n => ExprColumn(ColumnRef(n)))
      val stmt = SelectStmt(
        columns = groupByColumns :+ ExprColumn(Avg(ColumnRef(${ Expr(fieldName) })), Some("agg")),
        from = TableRef(q.getTableName),
        where = q.getWhereCondition,
        groupBy = groupFields.map(ColumnRef(_))
      )
      val keyDecoder = q.getKeyDecoder
      val tupleDecoder = new Decoder[(K, Option[BigDecimal])] {
        def decode(rs: java.sql.ResultSet, index: Int): (K, Option[BigDecimal]) = {
          val key = keyDecoder.decode(rs, index)
          val v = rs.getBigDecimal(index + keyDecoder.arity + 1)
          val value = if (rs.wasNull()) None else Option(v).map(BigDecimal(_))
          (key, value)
        }
        override def arity: Int = keyDecoder.arity + 1
      }
      GroupedAggregateQuery[(K, Option[BigDecimal])](stmt, tupleDecoder)
    }
  }

  /** Implement min on GroupedQuery - type-safe version */
  def minGroupedImpl[T: Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[R])]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val valueDecoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }

    '{
      val q = $queryExpr
      val groupFields = q.getGroupFields
      val groupByColumns = groupFields.map(n => ExprColumn(ColumnRef(n)))
      val stmt = SelectStmt(
        columns = groupByColumns :+ ExprColumn(Min(ColumnRef(${ Expr(fieldName) })), Some("agg")),
        from = TableRef(q.getTableName),
        where = q.getWhereCondition,
        groupBy = groupFields.map(ColumnRef(_))
      )
      val keyDecoder = q.getKeyDecoder
      val vDec = $valueDecoder
      val tupleDecoder = new Decoder[(K, Option[R])] {
        def decode(rs: java.sql.ResultSet, index: Int): (K, Option[R]) = {
          val key = keyDecoder.decode(rs, index)
          val v = rs.getObject(index + keyDecoder.arity + 1)
          val value = if (v == null) None else Some(vDec.decode(rs, index + keyDecoder.arity))
          (key, value)
        }
        override def arity: Int = keyDecoder.arity + 1
      }
      GroupedAggregateQuery[(K, Option[R])](stmt, tupleDecoder)
    }
  }

  /** Implement max on GroupedQuery - type-safe version */
  def maxGroupedImpl[T: Type, K: Type, R: Type](
    queryExpr: Expr[GroupedQuery[T, K]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[GroupedAggregateQuery[(K, Option[R])]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)
    val valueDecoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }

    '{
      val q = $queryExpr
      val groupFields = q.getGroupFields
      val groupByColumns = groupFields.map(n => ExprColumn(ColumnRef(n)))
      val stmt = SelectStmt(
        columns = groupByColumns :+ ExprColumn(Max(ColumnRef(${ Expr(fieldName) })), Some("agg")),
        from = TableRef(q.getTableName),
        where = q.getWhereCondition,
        groupBy = groupFields.map(ColumnRef(_))
      )
      val keyDecoder = q.getKeyDecoder
      val vDec = $valueDecoder
      val tupleDecoder = new Decoder[(K, Option[R])] {
        def decode(rs: java.sql.ResultSet, index: Int): (K, Option[R]) = {
          val key = keyDecoder.decode(rs, index)
          val v = rs.getObject(index + keyDecoder.arity + 1)
          val value = if (v == null) None else Some(vDec.decode(rs, index + keyDecoder.arity))
          (key, value)
        }
        override def arity: Int = keyDecoder.arity + 1
      }
      GroupedAggregateQuery[(K, Option[R])](stmt, tupleDecoder)
    }
  }

  // ========== Helper Methods ==========

  /** Parse condition lambda into AST ValueExpr */
  private def parseConditionToAST[T: Type](predicateExpr: Expr[T => Boolean], schema: TableSchemaInfo)(using Quotes): Expr[ValueExpr] = {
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

    val unwrapped = unwrap(predicateExpr.asTerm)
    extractLambda(unwrapped) match {
      case Some((paramName, body)) =>
        parseConditionBodyToAST(body, paramName, schema)
      case None =>
        report.errorAndAbort(s"Cannot parse predicate: ${predicateExpr.asTerm.show}")
    }
  }

  private def parseConditionBodyToAST(using Quotes)(body: quotes.reflect.Term, paramName: String, schema: TableSchemaInfo): Expr[ValueExpr] = {
    import quotes.reflect.*

    body match {
      case Apply(Select(left, op), List(right)) if isComparisonOp(op) =>
        val fieldName = extractFieldFromSelect(left, paramName, schema)
        val valueExpr = extractValueToLiteral(right)

        op match {
          case ">" =>
            '{ BinaryOp(ColumnRef(${ Expr(fieldName) }), BinaryOperator.Gt, $valueExpr) }
          case ">=" =>
            '{ BinaryOp(ColumnRef(${ Expr(fieldName) }), BinaryOperator.Ge, $valueExpr) }
          case "<" =>
            '{ BinaryOp(ColumnRef(${ Expr(fieldName) }), BinaryOperator.Lt, $valueExpr) }
          case "<=" =>
            '{ BinaryOp(ColumnRef(${ Expr(fieldName) }), BinaryOperator.Le, $valueExpr) }
          case "==" =>
            '{ BinaryOp(ColumnRef(${ Expr(fieldName) }), BinaryOperator.Eq, $valueExpr) }
          case "!=" =>
            '{ BinaryOp(ColumnRef(${ Expr(fieldName) }), BinaryOperator.Ne, $valueExpr) }
          case _ =>
            report.errorAndAbort(s"Unsupported operator: $op")
        }

      case Apply(Select(left, "equals"), List(right)) =>
        val fieldName = extractFieldFromSelect(left, paramName, schema)
        val valueExpr = extractValueToLiteral(right)
        '{ BinaryOp(ColumnRef(${ Expr(fieldName) }), BinaryOperator.Eq, $valueExpr) }

      case Apply(Select(left, "&&"), List(right)) =>
        val leftCond = parseConditionBodyToAST(left, paramName, schema)
        val rightCond = parseConditionBodyToAST(right, paramName, schema)
        '{ BinaryOp($leftCond, BinaryOperator.And, $rightCond) }

      case Apply(Select(left, "||"), List(right)) =>
        val leftCond = parseConditionBodyToAST(left, paramName, schema)
        val rightCond = parseConditionBodyToAST(right, paramName, schema)
        '{ BinaryOp($leftCond, BinaryOperator.Or, $rightCond) }

      case Apply(Select(inner, "unary_!"), Nil) =>
        val innerCond = parseConditionBodyToAST(inner, paramName, schema)
        '{ UnaryOp(UnaryOperator.Not, $innerCond) }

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

  private def extractValueToLiteral(using Quotes)(term: quotes.reflect.Term): Expr[ValueExpr] = {
    import quotes.reflect.*

    term match {
      case quotes.reflect.Literal(IntConstant(v)) => '{ sorm.ast.Literal(${ Expr(v) }) }
      case quotes.reflect.Literal(LongConstant(v)) => '{ sorm.ast.Literal(${ Expr(v) }) }
      case quotes.reflect.Literal(DoubleConstant(v)) => '{ sorm.ast.Literal(${ Expr(v) }) }
      case quotes.reflect.Literal(FloatConstant(v)) => '{ sorm.ast.Literal(${ Expr(v) }) }
      case quotes.reflect.Literal(StringConstant(v)) => '{ sorm.ast.Literal(${ Expr(v) }) }
      case quotes.reflect.Literal(BooleanConstant(v)) => '{ sorm.ast.Literal(${ Expr(v) }) }
      case Apply(Apply(TypeApply(Select(_, "lift"), _), List(value)), _) =>
        '{ sorm.ast.Literal(${ value.asExpr }) }
      case Apply(TypeApply(Select(_, "lift"), _), List(value)) =>
        '{ sorm.ast.Literal(${ value.asExpr }) }
      case _ =>
        '{ sorm.ast.Literal(${ term.asExpr }) }
    }
  }

  /** Parse projection and return field names */
  private def parseProjectionFields[T: Type, R: Type](projectionExpr: Expr[T => R], schema: TableSchemaInfo)(using Quotes): List[String] = {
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

    val unwrapped = unwrap(projectionExpr.asTerm)
    extractLambda(unwrapped) match {
      case Some((paramName, body)) =>
        parseProjectionBodyFields(body, paramName, schema)
      case None =>
        report.errorAndAbort(s"Cannot parse projection: ${projectionExpr.asTerm.show}")
    }
  }

  private def parseProjectionBodyFields(using Quotes)(body: quotes.reflect.Term, paramName: String, schema: TableSchemaInfo): List[String] = {
    import quotes.reflect.*

    body match {
      case Select(Ident(name), fieldName) if name == paramName =>
        val dbName = schema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
        List(dbName)

      case Apply(TypeApply(Select(_, "apply"), _), args) =>
        args.map {
          case Select(Ident(name), fieldName) if name == paramName =>
            schema.columns.find(_.scalaName == fieldName)
              .map(_.dbName)
              .getOrElse(toSnakeCase(fieldName))
          case other =>
            report.errorAndAbort(s"Cannot parse tuple element: ${other.show}")
        }

      case _ =>
        report.errorAndAbort(s"Cannot parse projection body: ${body.show}")
    }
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

  /** Extract field name from MappedQuery projection (may be single value or tuple) */
  private def extractMappedFieldName[R: Type, S: Type](expr: Expr[R => S])(using Quotes): String = {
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
          // Single field: _.field or v => v
          case Select(Ident(name), fieldName) if name == paramName =>
            toSnakeCase(fieldName)
          // Identity: v => v (use first field for single-field projected type)
          case Ident(name) if name == paramName =>
            // For single value MappedQuery, we need the column name
            // This is a bit tricky - for now just use the type name
            toSnakeCase(Type.show[S].split('.').last)
          // Tuple accessor: _._1, _._2, etc
          case Select(Ident(name), accessor) if name == paramName && accessor.startsWith("_") =>
            accessor
          case _ =>
            report.errorAndAbort(s"Cannot extract field name from mapped projection: ${body.show}")
        }
      case None =>
        report.errorAndAbort(s"Cannot parse expression: ${expr.asTerm.show}")
    }
  }

  // ========== DML Implementations ==========

  import sorm.action.{InsertAction, UpdateAction, DeleteAction, InsertReturning}
  import sorm.codec.Encoder

  /** Implement insert on TableQuery */
  def insertTableImpl[T <: Product: Type](
    queryExpr: Expr[TableQuery[T]],
    valueExpr: Expr[T]
  )(using Quotes): Expr[InsertAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    val columns = schema.columns.filterNot(_.isAutoIncrement)
    val columnNames = columns.map(_.dbName)

    // Build field value extractors at compile time
    val fieldValueExprs: List[Expr[ValueExpr]] = columns.map { col =>
      val allColumns = schema.columns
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
            val v = $valueExpr
            sorm.ast.Literal($encoder.toParam(${ Select('{ v }.asTerm, fieldSym).asExprOf[ft] }))
          }
      }
    }

    '{
      val stmt = InsertStmt(
        table = ${ Expr(tableName) },
        columns = ${ Expr.ofList(columnNames.map(Expr(_))) },
        values = List(${ Expr.ofList(fieldValueExprs) })
      )
      InsertAction[T](stmt)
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

    // Build field extractors that produce encoded values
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
          '{ (v: T) => $encoder.toParam(${ Select('{ v }.asTerm, fieldSym).asExprOf[ft] }) }
      }
    }

    '{
      val values = $valuesExpr
      val extractors: List[T => Any] = ${ Expr.ofList(fieldExtractors) }
      val colNames: List[String] = ${ Expr.ofList(columnNames.map(Expr(_))) }

      val valuesList = values.toList
      if (valuesList.isEmpty) {
        InsertAction.noOp[T](${ Expr(tableName) })
      } else {
        val rowValues: List[List[ValueExpr]] = valuesList.map { v =>
          extractors.map(ext => sorm.ast.Literal(ext(v)))
        }
        val stmt = InsertStmt(
          table = ${ Expr(tableName) },
          columns = colNames,
          values = rowValues
        )
        InsertAction[T](stmt)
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
    val assignments = parseCopyAssignmentsToAST[T](copyExpr, schema)

    if assignments.isEmpty then
      report.errorAndAbort("update requires at least one field assignment in copy()")

    '{
      val stmt = UpdateStmt(
        table = ${ Expr(tableName) },
        assignments = ${ Expr.ofList(assignments.map { case (name, valExpr) =>
          '{ (${ Expr(name) }, $valExpr) }
        }) },
        where = None
      )
      UpdateAction[T](stmt)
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
    val assignments = parseCopyAssignmentsToAST[T](copyExpr, schema)

    if assignments.isEmpty then
      report.errorAndAbort("update requires at least one field assignment in copy()")

    '{
      val q = $queryExpr
      val stmt = UpdateStmt(
        table = ${ Expr(tableName) },
        assignments = ${ Expr.ofList(assignments.map { case (name, valExpr) =>
          '{ (${ Expr(name) }, $valExpr) }
        }) },
        where = Some(q.getCondition)
      )
      UpdateAction[T](stmt)
    }
  }

  /** Implement delete on TableQuery */
  def deleteTableImpl[T <: Product: Type](queryExpr: Expr[TableQuery[T]])(using Quotes): Expr[DeleteAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName

    '{
      val stmt = DeleteStmt(
        table = ${ Expr(tableName) },
        where = None
      )
      DeleteAction[T](stmt)
    }
  }

  /** Implement delete on FilteredQuery */
  def deleteFilteredImpl[T <: Product: Type](queryExpr: Expr[FilteredQuery[T]])(using Quotes): Expr[DeleteAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName

    '{
      val q = $queryExpr
      val stmt = DeleteStmt(
        table = ${ Expr(tableName) },
        where = Some(q.getCondition)
      )
      DeleteAction[T](stmt)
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
      val originalStmt = a.getStmt
      val newStmt = originalStmt.copy(returning = Some(List(${ Expr(fieldName) })))
      InsertReturning[R](newStmt, $decoder)
    }
  }

  // ========== Copy Assignment Parsing for UPDATE ==========

  /** Parse copy lambda (e.g., u => u.copy(name = "new")) into AST assignments */
  private def parseCopyAssignmentsToAST[T: Type](
    expr: Expr[T => T],
    schema: TableSchemaInfo
  )(using Quotes): List[(String, Expr[ValueExpr])] = {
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
        parseCopyBodyToAST(body, paramName, schema)
      case None =>
        report.errorAndAbort(s"Cannot parse update expression: ${expr.asTerm.show}")
    }
  }

  private def parseCopyBodyToAST(using Quotes)(
    body: quotes.reflect.Term,
    paramName: String,
    schema: TableSchemaInfo
  ): List[(String, Expr[ValueExpr])] = {
    import quotes.reflect.*

    body match {
      case Apply(Select(Ident(name), "copy"), args) if name == paramName =>
        extractNamedArgsToAST(args, schema)

      case Apply(Apply(TypeApply(Select(Ident(name), "copy"), _), args), _) if name == paramName =>
        extractNamedArgsToAST(args, schema)

      case Apply(Apply(Select(Ident(name), "copy"), args), _) if name == paramName =>
        extractNamedArgsToAST(args, schema)

      case Inlined(_, _, inner) =>
        parseCopyBodyToAST(inner, paramName, schema)

      case _ =>
        report.errorAndAbort(
          s"update expects copy syntax like: u => u.copy(field = value). Got: ${body.show}"
        )
    }
  }

  private def extractNamedArgsToAST(using Quotes)(
    args: List[quotes.reflect.Term],
    schema: TableSchemaInfo
  ): List[(String, Expr[ValueExpr])] = {
    import quotes.reflect.*

    val fieldNames = schema.columns.map(_.scalaName)

    args.zipWithIndex.flatMap { case (arg, idx) =>
      arg match {
        case NamedArg(name, value) =>
          val dbName = schema.columns.find(_.scalaName == name)
            .map(_.dbName)
            .getOrElse(toSnakeCase(name))
          Some((dbName, extractValueToASTLiteral(value)))

        case term if !isDefaultPlaceholder(term) =>
          if idx < fieldNames.size then
            val scalaName = fieldNames(idx)
            val dbName = schema.columns.find(_.scalaName == scalaName)
              .map(_.dbName)
              .getOrElse(toSnakeCase(scalaName))
            Some((dbName, extractValueToASTLiteral(term)))
          else
            None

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

  private def extractValueToASTLiteral(using Quotes)(term: quotes.reflect.Term): Expr[ValueExpr] = {
    import quotes.reflect.*

    term match {
      case quotes.reflect.Literal(IntConstant(v)) => '{ sorm.ast.Literal(${ Expr(v) }) }
      case quotes.reflect.Literal(LongConstant(v)) => '{ sorm.ast.Literal(${ Expr(v) }) }
      case quotes.reflect.Literal(DoubleConstant(v)) => '{ sorm.ast.Literal(${ Expr(v) }) }
      case quotes.reflect.Literal(FloatConstant(v)) => '{ sorm.ast.Literal(${ Expr(v) }) }
      case quotes.reflect.Literal(StringConstant(v)) => '{ sorm.ast.Literal(${ Expr(v) }) }
      case quotes.reflect.Literal(BooleanConstant(v)) => '{ sorm.ast.Literal(${ Expr(v) }) }

      case Apply(TypeApply(Select(_, "lift"), _), List(value)) =>
        '{ sorm.ast.Literal(${ value.asExpr }) }

      case Apply(Apply(TypeApply(Select(_, "lift"), _), List(value)), _) =>
        '{ sorm.ast.Literal(${ value.asExpr }) }

      case _ =>
        '{ sorm.ast.Literal(${ term.asExpr }) }
    }
  }
}
