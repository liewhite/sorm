package sorm.`macro`

import scala.quoted.*
import sorm.ast.*
import sorm.query.*
import sorm.codec.Decoder
import sorm.dsl.SortNulls

/** Macro implementations for Query Step types
  *
  * Generates AST (SelectStmt) instead of jOOQ DSL code.
  */
object QueryStepMacro {

  import MacroHelpers.{readSchema, toSnakeCase, unwrap, extractLambda, extractFieldName, extractFieldNameSimple, TableSchemaInfo, ColumnSchemaInfo}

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
  def filterTableImpl[T <: Product : Type](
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
  def mapTableImpl[T <: Product : Type, R: Type](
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
  def mapFilteredImpl[T <: Product : Type, R: Type](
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
  def sortByTableImpl[T <: Product : Type, R: Type](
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
  def sortByFilteredImpl[T <: Product : Type, R: Type](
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

    val fieldName = extractFieldNameSimple[R, S](orderExpr)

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
  // NOTE: Aggregate methods (count, sum, avg, min, max) have been moved to AggregateMacro.scala
  // They now use the Aggregatable type class and AggregateBuilder for unified implementation.

  // ========== GroupBy Implementation ==========

  /** Implement groupBy on TableQuery */
  def groupByTableImpl[T <: Product : Type, K: Type](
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
  def groupByFilteredImpl[T <: Product : Type, K: Type](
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

  // ========== Helper Methods ==========

  /** Parse condition lambda into AST ValueExpr */
  private def parseConditionToAST[T: Type](predicateExpr: Expr[T => Boolean], schema: TableSchemaInfo)(using Quotes): Expr[ValueExpr] = {
    import quotes.reflect.*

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
