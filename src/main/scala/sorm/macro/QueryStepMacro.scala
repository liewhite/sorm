package sorm.`macro`

import scala.quoted.*
import sorm.ast.*
import sorm.query.*
import sorm.codec.Decoder
import sorm.dsl.SortNulls
import sorm.dialect.Dialect

/** Macro implementations for Query Step types
  *
  * Generates AST (SelectStmt) instead of jOOQ DSL code.
  */
object QueryStepMacro {

  import MacroHelpers.{readSchema, toSnakeCase, unwrap, extractLambda, extractFieldName, extractFieldNameSimple, TableSchemaInfo, ColumnSchemaInfo}

  // ========== TableQuery Creation ==========

  /** Implement query[T] - generates TableQuery[T, D] with AST */
  def queryImpl[T <: Product: Type, D <: Dialect: Type](dialectExpr: Expr[D])(using Quotes): Expr[TableQuery[T, D]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    val columnNames = schema.columns.map(_.dbName)

    val decoder = Expr.summon[Decoder[T]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[T]}")
    }

    '{
      TableQuery[T, D](
        ${ Expr(tableName) },
        ${ Expr.ofList(columnNames.map(Expr(_))) },
        $decoder,
        $dialectExpr
      )
    }
  }

  // ========== Filter Implementation ==========

  /** Implement filter on TableQuery - returns FilteredQuery with AST */
  def filterTableImpl[T <: Product : Type, D <: Dialect : Type](
    queryExpr: Expr[TableQuery[T, D]],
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
        q.getDecoder,
        q.dialect
      )
    }
  }

  // ========== Map Implementation ==========

  /** Implement map on TableQuery - returns MappedQuery with AST
    * 当投影为 tuple 时，返回 NamedTuple 类型
    */
  def mapTableImpl[T <: Product : Type, D <: Dialect : Type, R: Type](
    queryExpr: Expr[TableQuery[T, D]],
    projectionExpr: Expr[T => R]
  )(using Quotes): Expr[MappedQuery[?]] = {
    import quotes.reflect.*

    val schema = readSchema[T]

    // 解析投影，获取数据库字段名和 Scala 字段名
    val unwrapped = unwrap(projectionExpr.asTerm)
    val projectionInfo = extractLambda(unwrapped) match {
      case Some((paramName, body)) =>
        parseProjectionWithScalaNames(body, paramName, schema)
      case None =>
        report.errorAndAbort(s"Cannot parse projection: ${projectionExpr.asTerm.show}")
    }

    val fieldNames = projectionInfo.dbNames
    val scalaNames = projectionInfo.scalaNames
    val fieldNamesExpr = Expr(fieldNames)

    // 检查是否是 tuple 投影（多个字段）
    if scalaNames.length > 1 then
      // 构造 NamedTuple 类型
      buildNamedTupleResult[T, D, R](queryExpr, fieldNamesExpr, scalaNames, schema)
    else
      // 单字段投影，直接返回原类型
      val decoder = Expr.summon[Decoder[R]].getOrElse {
        report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
      }
      '{
        val q = $queryExpr
        MappedQuery[R](
          q.getTableName,
          $fieldNamesExpr,
          None,
          $decoder,
          q.dialect
        )
      }
  }

  /** 构建 NamedTuple 结果的辅助方法 */
  private def buildNamedTupleResult[T <: Product : Type, D <: Dialect : Type, R: Type](
    queryExpr: Expr[TableQuery[T, D]],
    fieldNamesExpr: Expr[List[String]],
    scalaNames: List[String],
    schema: TableSchemaInfo
  )(using Quotes): Expr[MappedQuery[?]] = {
    import quotes.reflect.*

    // 从 R 类型提取元素类型
    val rTypeRepr = TypeRepr.of[R]
    val elemTypes: List[TypeRepr] = rTypeRepr match {
      case AppliedType(_, args) if rTypeRepr <:< TypeRepr.of[Tuple] =>
        args
      case _ =>
        report.errorAndAbort(s"Expected tuple type, got: ${rTypeRepr.show}")
    }

    // 构造 NamedTuple 类型: NamedTuple[("name", "age", ...), (String, Int, ...)]
    val namesType = buildLiteralTupleType(scalaNames)
    val valuesType = rTypeRepr

    val namedTupleType = TypeRepr.of[scala.NamedTuple.NamedTuple].appliedTo(List(namesType, valuesType))

    namedTupleType.asType match {
      case '[nt] =>
        val decoder = Expr.summon[Decoder[nt]].getOrElse {
          report.errorAndAbort(s"No Decoder found for NamedTuple type ${namedTupleType.show}")
        }
        '{
          val q = $queryExpr
          MappedQuery[nt](
            q.getTableName,
            $fieldNamesExpr,
            None,
            $decoder,
            q.dialect
          )
        }
    }
  }

  /** 构建字面量 tuple 类型：("name", "age") */
  private def buildLiteralTupleType(names: List[String])(using Quotes): quotes.reflect.TypeRepr = {
    import quotes.reflect.*

    names match {
      case Nil => TypeRepr.of[EmptyTuple]
      case head :: tail =>
        val headType = ConstantType(StringConstant(head))
        val tailType = buildLiteralTupleType(tail)
        TypeRepr.of[*:].appliedTo(List(headType, tailType))
    }
  }

  /** 投影信息：数据库字段名和 Scala 字段名 */
  private case class ProjectionInfo(dbNames: List[String], scalaNames: List[String])

  /** 解析投影，同时返回数据库字段名和 Scala 字段名 */
  private def parseProjectionWithScalaNames(using Quotes)(
    body: quotes.reflect.Term,
    paramName: String,
    schema: TableSchemaInfo
  ): ProjectionInfo = {
    import quotes.reflect.*

    body match {
      case Select(Ident(name), fieldName) if name == paramName =>
        val dbName = schema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
        ProjectionInfo(List(dbName), List(fieldName))

      case Apply(TypeApply(Select(_, "apply"), _), args) =>
        val pairs = args.map {
          case Select(Ident(name), fieldName) if name == paramName =>
            val dbName = schema.columns.find(_.scalaName == fieldName)
              .map(_.dbName)
              .getOrElse(toSnakeCase(fieldName))
            (dbName, fieldName)
          case other =>
            report.errorAndAbort(s"Cannot parse tuple element: ${other.show}")
        }
        ProjectionInfo(pairs.map(_._1), pairs.map(_._2))

      case _ =>
        report.errorAndAbort(s"Cannot parse projection body: ${body.show}")
    }
  }

  /** Implement map on FilteredQuery - returns MappedQuery with AST
    * 当投影为 tuple 时，返回 NamedTuple 类型
    */
  def mapFilteredImpl[T <: Product : Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    projectionExpr: Expr[T => R]
  )(using Quotes): Expr[MappedQuery[?]] = {
    import quotes.reflect.*

    val schema = readSchema[T]

    // 解析投影，获取数据库字段名和 Scala 字段名
    val unwrapped = unwrap(projectionExpr.asTerm)
    val projectionInfo = extractLambda(unwrapped) match {
      case Some((paramName, body)) =>
        parseProjectionWithScalaNames(body, paramName, schema)
      case None =>
        report.errorAndAbort(s"Cannot parse projection: ${projectionExpr.asTerm.show}")
    }

    val fieldNames = projectionInfo.dbNames
    val scalaNames = projectionInfo.scalaNames
    val fieldNamesExpr = Expr(fieldNames)

    // 检查是否是 tuple 投影（多个字段）
    if scalaNames.length > 1 then
      // 构造 NamedTuple 类型
      buildNamedTupleResultFiltered[T, R](queryExpr, fieldNamesExpr, scalaNames, schema)
    else
      // 单字段投影，直接返回原类型
      val decoder = Expr.summon[Decoder[R]].getOrElse {
        report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
      }
      '{
        val q = $queryExpr
        MappedQuery[R](
          q.getTableName,
          $fieldNamesExpr,
          Some(q.getCondition),
          $decoder,
          q.dialect
        )
      }
  }

  /** 构建 NamedTuple 结果的辅助方法 (FilteredQuery 版本) */
  private def buildNamedTupleResultFiltered[T <: Product : Type, R: Type](
    queryExpr: Expr[FilteredQuery[T]],
    fieldNamesExpr: Expr[List[String]],
    scalaNames: List[String],
    schema: TableSchemaInfo
  )(using Quotes): Expr[MappedQuery[?]] = {
    import quotes.reflect.*

    // 从 R 类型提取元素类型
    val rTypeRepr = TypeRepr.of[R]

    // 构造 NamedTuple 类型: NamedTuple[("name", "age", ...), (String, Int, ...)]
    val namesType = buildLiteralTupleType(scalaNames)
    val valuesType = rTypeRepr

    val namedTupleType = TypeRepr.of[scala.NamedTuple.NamedTuple].appliedTo(List(namesType, valuesType))

    namedTupleType.asType match {
      case '[nt] =>
        val decoder = Expr.summon[Decoder[nt]].getOrElse {
          report.errorAndAbort(s"No Decoder found for NamedTuple type ${namedTupleType.show}")
        }
        '{
          val q = $queryExpr
          MappedQuery[nt](
            q.getTableName,
            $fieldNamesExpr,
            Some(q.getCondition),
            $decoder,
            q.dialect
          )
        }
    }
  }

  // ========== SortBy Implementation ==========

  /** Implement sortBy on TableQuery - returns SortedQuery with AST */
  def sortByTableImpl[T <: Product : Type, D <: Dialect : Type, R: Type](
    queryExpr: Expr[TableQuery[T, D]],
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
      SortedQuery[T](q.stmt.copy(orderBy = List(orderClause)), q.decoder, q.dialect)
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
      SortedQuery[T](q.stmt.copy(orderBy = List(orderClause)), q.decoder, q.dialect)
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
      SortedQuery[R](q.stmt.copy(orderBy = List(orderClause)), q.decoder, q.dialect)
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
      SortedQuery[T](q.stmt.copy(orderBy = List(orderClause)), q.getDecoder, q.dialect)
    }
  }

  // ========== Aggregate Implementations ==========
  // NOTE: Aggregate methods (count, sum, avg, min, max) have been moved to AggregateMacro.scala
  // They now use the Aggregatable type class and AggregateBuilder for unified implementation.

  // ========== GroupBy Implementation ==========

  /** Implement groupBy on TableQuery */
  def groupByTableImpl[T <: Product : Type, D <: Dialect : Type, K: Type](
    queryExpr: Expr[TableQuery[T, D]],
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
        ${ Expr(schema.tableName) },
        List(${ Expr(fieldName) }),
        None,
        $keyDecoder,
        q.dialect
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
        $keyDecoder,
        q.dialect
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
        // Check if left side is a Math function call
        left match {
          case Apply(Select(mathObj, funcName), List(fieldAccess))
            if isMathObject(mathObj.show) && isMathFuncName(funcName) =>
            // Math function comparison (e.g., Math.abs(u.age) > 10)
            val fieldName = extractFieldFromSelect(fieldAccess, paramName, schema)
            val sqlFuncName = getMathFunctionName(funcName)
            val valueExpr = extractValueToLiteral(right)
            val funcExpr = '{ FunctionCall(${ Expr(sqlFuncName) }, List(ColumnRef(${ Expr(fieldName) }))) }
            op match {
              case ">" => '{ BinaryOp($funcExpr, BinaryOperator.Gt, $valueExpr) }
              case ">=" => '{ BinaryOp($funcExpr, BinaryOperator.Ge, $valueExpr) }
              case "<" => '{ BinaryOp($funcExpr, BinaryOperator.Lt, $valueExpr) }
              case "<=" => '{ BinaryOp($funcExpr, BinaryOperator.Le, $valueExpr) }
              case "==" => '{ BinaryOp($funcExpr, BinaryOperator.Eq, $valueExpr) }
              case "!=" => '{ BinaryOp($funcExpr, BinaryOperator.Ne, $valueExpr) }
              case _ => report.errorAndAbort(s"Unsupported operator: $op")
            }
          case _ =>
            // Regular field comparison (e.g., u.age > 10)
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

      // Date comparison: isAfter/isBefore methods
      case Apply(Select(fieldAccess, "isAfter"), List(rhs)) =>
        val fieldName = extractFieldFromSelect(fieldAccess, paramName, schema)
        val valueExpr = extractValueToLiteral(rhs)
        '{ BinaryOp(ColumnRef(${ Expr(fieldName) }), BinaryOperator.Gt, $valueExpr) }

      case Apply(Select(fieldAccess, "isBefore"), List(rhs)) =>
        val fieldName = extractFieldFromSelect(fieldAccess, paramName, schema)
        val valueExpr = extractValueToLiteral(rhs)
        '{ BinaryOp(ColumnRef(${ Expr(fieldName) }), BinaryOperator.Lt, $valueExpr) }

      // String methods: startsWith, endsWith, contains
      case Apply(Select(fieldAccess, "startsWith"), List(Literal(StringConstant(str)))) =>
        val fieldName = extractFieldFromSelect(fieldAccess, paramName, schema)
        val likePattern = str + "%"
        '{ BinaryOp(
          ColumnRef(${ Expr(fieldName) }),
          BinaryOperator.Like,
          sorm.ast.Literal(sorm.ast.SqlParam.StringP(${ Expr(likePattern) }))
        ) }

      case Apply(Select(fieldAccess, "endsWith"), List(Literal(StringConstant(str)))) =>
        val fieldName = extractFieldFromSelect(fieldAccess, paramName, schema)
        val likePattern = "%" + str
        '{ BinaryOp(
          ColumnRef(${ Expr(fieldName) }),
          BinaryOperator.Like,
          sorm.ast.Literal(sorm.ast.SqlParam.StringP(${ Expr(likePattern) }))
        ) }

      case Apply(Select(fieldAccess, "contains"), List(Literal(StringConstant(str)))) =>
        val fieldName = extractFieldFromSelect(fieldAccess, paramName, schema)
        val likePattern = "%" + str + "%"
        '{ BinaryOp(
          ColumnRef(${ Expr(fieldName) }),
          BinaryOperator.Like,
          sorm.ast.Literal(sorm.ast.SqlParam.StringP(${ Expr(likePattern) }))
        ) }

      case _ =>
        report.errorAndAbort(s"Cannot parse condition: ${body.show}")
    }
  }

  private def isComparisonOp(op: String): Boolean =
    Set(">", ">=", "<", "<=", "==", "!=").contains(op)

  /** Check if this is a Math object (java.lang.Math or scala.math) */
  private def isMathObject(objName: String): Boolean = {
    objName.contains("Math") || objName.endsWith("math.package")
  }

  /** Check if this is a supported Math function */
  private def isMathFuncName(funcName: String): Boolean = {
    Set("abs", "round", "ceil", "floor", "sqrt", "pow").contains(funcName)
  }

  /** Get SQL function name from Scala Math function */
  private def getMathFunctionName(scalaFunc: String): String = scalaFunc match {
    case "abs" => "ABS"
    case "round" => "ROUND"
    case "ceil" => "CEIL"
    case "floor" => "FLOOR"
    case "sqrt" => "SQRT"
    case "pow" => "POWER"
    case other => other.toUpperCase
  }

  private def extractFieldFromSelect(using Quotes)(term: quotes.reflect.Term, paramName: String, schema: TableSchemaInfo): String = {
    import quotes.reflect.*

    term match {
      case Select(Ident(name), fieldName) if name == paramName =>
        schema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
      // Handle explicit type conversions like .toDouble, .toInt, etc.
      case Apply(Select(Select(Ident(name), fieldName), conversionMethod), Nil)
        if name == paramName && isTypeConversion(conversionMethod) =>
        schema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
      // Handle implicit conversions like int2double(u.age), int2float(u.age)
      case Apply(Select(_, conversionMethod), List(Select(Ident(name), fieldName)))
        if name == paramName && isImplicitConversion(conversionMethod) =>
        schema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
      case _ =>
        report.errorAndAbort(s"Cannot extract field from: ${term.show}")
    }
  }

  private def isTypeConversion(method: String): Boolean = {
    Set("toDouble", "toInt", "toLong", "toFloat", "toByte", "toShort").contains(method)
  }

  private def isImplicitConversion(method: String): Boolean = {
    Set("int2double", "int2float", "int2long", "long2double", "long2float",
        "float2double", "double2int", "double2float").contains(method)
  }

  private def extractValueToLiteral(using Quotes)(term: quotes.reflect.Term): Expr[ValueExpr] = {
    import quotes.reflect.*

    term match {
      case quotes.reflect.Literal(IntConstant(v)) => '{ sorm.ast.Literal(sorm.ast.SqlParam.IntP(${ Expr(v) })) }
      case quotes.reflect.Literal(LongConstant(v)) => '{ sorm.ast.Literal(sorm.ast.SqlParam.LongP(${ Expr(v) })) }
      case quotes.reflect.Literal(DoubleConstant(v)) => '{ sorm.ast.Literal(sorm.ast.SqlParam.DoubleP(${ Expr(v) })) }
      case quotes.reflect.Literal(FloatConstant(v)) => '{ sorm.ast.Literal(sorm.ast.SqlParam.FloatP(${ Expr(v) })) }
      case quotes.reflect.Literal(StringConstant(v)) => '{ sorm.ast.Literal(sorm.ast.SqlParam.StringP(${ Expr(v) })) }
      case quotes.reflect.Literal(BooleanConstant(v)) => '{ sorm.ast.Literal(sorm.ast.SqlParam.BooleanP(${ Expr(v) })) }

      // Instant.now() -> CURRENT_TIMESTAMP
      case Apply(Select(instantObj, "now"), Nil) if isInstantObject(instantObj.show) =>
        '{ FunctionCall("CURRENT_TIMESTAMP", Nil) }

      case _ =>
        // 对于其他类型，使用 Encoder.toParam 来获取 SqlParam
        // 使用 widen 避免 singleton 类型（如变量名）导致 Encoder 查找失败
        term.tpe.widen.asType match {
          case '[t] =>
            val encoder = Expr.summon[sorm.codec.Encoder[t]].getOrElse {
              report.errorAndAbort(s"No Encoder found for type ${term.tpe.widen.show}")
            }
            '{ sorm.ast.Literal($encoder.toParam(${ term.asExprOf[t] })) }
        }
    }
  }

  private def isInstantObject(objName: String): Boolean = {
    objName.contains("Instant")
  }



  // ========== DML Implementations ==========

  import sorm.action.{InsertAction, UpdateAction, DeleteAction, InsertReturning}
  import sorm.codec.Encoder

  /** Implement insert on TableQuery */
  def insertTableImpl[T <: Product: Type, D <: Dialect : Type](
    queryExpr: Expr[TableQuery[T, D]],
    valueExpr: Expr[T]
  )(using Quotes): Expr[InsertAction[T, D]] = {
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
      val q = $queryExpr
      val stmt = InsertStmt(
        table = ${ Expr(tableName) },
        columns = ${ Expr.ofList(columnNames.map(Expr(_))) },
        values = List(${ Expr.ofList(fieldValueExprs) })
      )
      InsertAction[T, D](stmt, q.dialect)
    }
  }

  /** Implement insertAll on TableQuery */
  def insertAllTableImpl[T <: Product: Type, D <: Dialect : Type](
    queryExpr: Expr[TableQuery[T, D]],
    valuesExpr: Expr[Iterable[T]]
  )(using Quotes): Expr[InsertAction[T, D]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    val columns = schema.columns.filterNot(_.isAutoIncrement)
    val columnNames = columns.map(_.dbName)

    // Build field extractors that produce encoded values
    val fieldExtractors: List[Expr[T => sorm.ast.SqlParam]] = columns.map { col =>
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
      val q = $queryExpr
      val values = $valuesExpr
      val extractors: List[T => sorm.ast.SqlParam] = ${ Expr.ofList(fieldExtractors) }
      val colNames: List[String] = ${ Expr.ofList(columnNames.map(Expr(_))) }

      val valuesList = values.toList
      if (valuesList.isEmpty) {
        InsertAction.noOp[T, D](${ Expr(tableName) }, q.dialect)
      } else {
        val rowValues: List[List[ValueExpr]] = valuesList.map { v =>
          extractors.map(ext => sorm.ast.Literal(ext(v)))
        }
        val stmt = InsertStmt(
          table = ${ Expr(tableName) },
          columns = colNames,
          values = rowValues
        )
        InsertAction[T, D](stmt, q.dialect)
      }
    }
  }

  /** Implement update on TableQuery using copy syntax */
  def updateTableImpl[T <: Product: Type, D <: Dialect: Type](
    queryExpr: Expr[TableQuery[T, D]],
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
        where = None
      )
      UpdateAction[T](stmt, q.dialect)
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
      UpdateAction[T](stmt, q.dialect)
    }
  }

  /** Implement returningGenerated on InsertAction */
  def returningImpl[T <: Product: Type, D <: sorm.dialect.Dialect: Type, R: Type](
    actionExpr: Expr[InsertAction[T, D]],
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
      InsertReturning[R](newStmt, $decoder, a.dialect)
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
      case quotes.reflect.Literal(IntConstant(v)) => '{ sorm.ast.Literal(sorm.ast.SqlParam.IntP(${ Expr(v) })) }
      case quotes.reflect.Literal(LongConstant(v)) => '{ sorm.ast.Literal(sorm.ast.SqlParam.LongP(${ Expr(v) })) }
      case quotes.reflect.Literal(DoubleConstant(v)) => '{ sorm.ast.Literal(sorm.ast.SqlParam.DoubleP(${ Expr(v) })) }
      case quotes.reflect.Literal(FloatConstant(v)) => '{ sorm.ast.Literal(sorm.ast.SqlParam.FloatP(${ Expr(v) })) }
      case quotes.reflect.Literal(StringConstant(v)) => '{ sorm.ast.Literal(sorm.ast.SqlParam.StringP(${ Expr(v) })) }
      case quotes.reflect.Literal(BooleanConstant(v)) => '{ sorm.ast.Literal(sorm.ast.SqlParam.BooleanP(${ Expr(v) })) }
      case _ =>
        // 对于其他类型，使用 Encoder.toParam 来获取 SqlParam
        // 使用 widen 避免 singleton 类型（如变量名）导致 Encoder 查找失败
        term.tpe.widen.asType match {
          case '[t] =>
            val encoder = Expr.summon[sorm.codec.Encoder[t]].getOrElse {
              report.errorAndAbort(s"No Encoder found for type ${term.tpe.widen.show}")
            }
            '{ sorm.ast.Literal($encoder.toParam(${ term.asExprOf[t] })) }
        }
    }
  }

  // ========== JOIN Implementation ==========

  /** Implement .on() for JoinBuilder - creates JoinedQuery */
  def joinOnImpl[L <: Product: Type, R <: Product: Type](
    builderExpr: Expr[JoinBuilder[L, R]],
    conditionExpr: Expr[(L, R) => Boolean]
  )(using Quotes): Expr[JoinedQuery[L, R]] = {
    import quotes.reflect.*

    val leftSchema = readSchema[L]
    val rightSchema = readSchema[R]

    // Parse JOIN condition (supports: (l, r) => l.id == r.userId)
    val conditionAST = parseJoinCondition[L, R](conditionExpr, leftSchema, rightSchema)

    '{
      val builder = $builderExpr
      val left = builder.left
      val right = builder.right

      // Build FROM clause with JOIN
      val leftTableName = left.getTableName
      val rightTableName = right.getTableName
      val leftTable = TableRef(leftTableName)
      val rightTable = TableRef(rightTableName)
      val joinClause = JoinClause(leftTable, rightTable, builder.joinType, $conditionAST)

      // Build SELECT columns from both tables with table prefix
      val leftColumns = left.getColumns.map(c => ExprColumn(ColumnRef(c, Some(leftTableName))))
      val rightColumns = right.getColumns.map(c => ExprColumn(ColumnRef(c, Some(rightTableName))))
      val allColumns = leftColumns ++ rightColumns

      val stmt = SelectStmt(
        columns = allColumns,
        from = joinClause
      )

      JoinedQuery[L, R](
        stmt,
        left.getDecoder,
        right.getDecoder,
        left.getColumns,
        right.getColumns,
        left.dialect
      )
    }
  }

  /** Parse JOIN condition: (l, r) => l.field == r.field */
  private def parseJoinCondition[L: Type, R: Type](
    conditionExpr: Expr[(L, R) => Boolean],
    leftSchema: TableSchemaInfo,
    rightSchema: TableSchemaInfo
  )(using Quotes): Expr[ValueExpr] = {
    import quotes.reflect.*

    val unwrapped = unwrap(conditionExpr.asTerm)
    unwrapped match {
      case Lambda(params, body) if params.length == 2 =>
        val leftParam = params(0).name
        val rightParam = params(1).name
        parseJoinConditionBody(body, leftParam, rightParam, leftSchema, rightSchema)
      case _ =>
        report.errorAndAbort(s"JOIN condition must be a lambda with 2 parameters: (l, r) => condition")
    }
  }

  /** Parse JOIN condition body */
  private def parseJoinConditionBody(using Quotes)(
    body: quotes.reflect.Term,
    leftParam: String,
    rightParam: String,
    leftSchema: TableSchemaInfo,
    rightSchema: TableSchemaInfo
  ): Expr[ValueExpr] = {
    import quotes.reflect.*

    body match {
      // Handle comparison operators: l.field == r.field, o.total > 100, etc.
      case Apply(Select(left, op), List(right)) if isComparisonOp(op) =>
        val leftFieldOrValue = parseJoinFieldOrValue(left, leftParam, rightParam, leftSchema, rightSchema)
        val rightFieldOrValue = parseJoinFieldOrValue(right, leftParam, rightParam, leftSchema, rightSchema)

        op match {
          case "==" | "===" =>
            '{ BinaryOp($leftFieldOrValue, BinaryOperator.Eq, $rightFieldOrValue) }
          case "!=" | "!==" =>
            '{ BinaryOp($leftFieldOrValue, BinaryOperator.Ne, $rightFieldOrValue) }
          case ">" =>
            '{ BinaryOp($leftFieldOrValue, BinaryOperator.Gt, $rightFieldOrValue) }
          case ">=" =>
            '{ BinaryOp($leftFieldOrValue, BinaryOperator.Ge, $rightFieldOrValue) }
          case "<" =>
            '{ BinaryOp($leftFieldOrValue, BinaryOperator.Lt, $rightFieldOrValue) }
          case "<=" =>
            '{ BinaryOp($leftFieldOrValue, BinaryOperator.Le, $rightFieldOrValue) }
          case _ =>
            report.errorAndAbort(s"Unsupported comparison operator: $op")
        }

      // Handle logical operators: l.id == r.userId && l.active
      case Apply(Select(left, op), List(right)) if op == "&&" =>
        val leftCond = parseJoinConditionBody(left, leftParam, rightParam, leftSchema, rightSchema)
        val rightCond = parseJoinConditionBody(right, leftParam, rightParam, leftSchema, rightSchema)
        '{ BinaryOp($leftCond, BinaryOperator.And, $rightCond) }

      case Apply(Select(left, op), List(right)) if op == "||" =>
        val leftCond = parseJoinConditionBody(left, leftParam, rightParam, leftSchema, rightSchema)
        val rightCond = parseJoinConditionBody(right, leftParam, rightParam, leftSchema, rightSchema)
        '{ BinaryOp($leftCond, BinaryOperator.Or, $rightCond) }

      case _ =>
        report.errorAndAbort(s"Unsupported JOIN condition: ${body.show}")
    }
  }

  /** Parse field reference or literal value in JOIN condition */
  private def parseJoinFieldOrValue(using Quotes)(
    term: quotes.reflect.Term,
    leftParam: String,
    rightParam: String,
    leftSchema: TableSchemaInfo,
    rightSchema: TableSchemaInfo
  ): Expr[ValueExpr] = {
    import quotes.reflect.*

    term match {
      // Field reference from left table
      case Select(Ident(paramName), fieldName) if paramName == leftParam =>
        val dbName = leftSchema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
        val tableName = leftSchema.tableName
        '{ ColumnRef(${ Expr(dbName) }, Some(${ Expr(tableName) })) }

      // Field reference from right table
      case Select(Ident(paramName), fieldName) if paramName == rightParam =>
        val dbName = rightSchema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
        val tableName = rightSchema.tableName
        '{ ColumnRef(${ Expr(dbName) }, Some(${ Expr(tableName) })) }

      // Literal value
      case _ =>
        extractValueToLiteral(term)
    }
  }

  /** Parse field reference in JOIN condition (l.id or r.userId) */
  private def parseJoinField(using Quotes)(
    term: quotes.reflect.Term,
    leftParam: String,
    rightParam: String,
    leftSchema: TableSchemaInfo,
    rightSchema: TableSchemaInfo,
    isLeft: Boolean
  ): Expr[ValueExpr] = {
    import quotes.reflect.*

    term match {
      case Select(Ident(paramName), fieldName) if paramName == leftParam =>
        val dbName = leftSchema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
        val tableName = leftSchema.tableName
        '{ ColumnRef(${ Expr(dbName) }, Some(${ Expr(tableName) })) }

      case Select(Ident(paramName), fieldName) if paramName == rightParam =>
        val dbName = rightSchema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
        val tableName = rightSchema.tableName
        '{ ColumnRef(${ Expr(dbName) }, Some(${ Expr(tableName) })) }

      case _ =>
        report.errorAndAbort(s"Expected field reference (l.field or r.field), got: ${term.show}")
    }
  }

  /** Implement filter on JoinedQuery */
  def filterJoinedImpl[L <: Product: Type, R <: Product: Type](
    queryExpr: Expr[JoinedQuery[L, R]],
    predicateExpr: Expr[(L, R) => Boolean]
  )(using Quotes): Expr[JoinedQuery[L, R]] = {
    import quotes.reflect.*

    val leftSchema = readSchema[L]
    val rightSchema = readSchema[R]
    val conditionAST = parseJoinCondition[L, R](predicateExpr, leftSchema, rightSchema)

    '{
      val q = $queryExpr
      val currentStmt = q.getStmt
      val updatedStmt = currentStmt.where match {
        case Some(existing) => currentStmt.copy(where = Some(BinaryOp(existing, BinaryOperator.And, $conditionAST)))
        case None => currentStmt.copy(where = Some($conditionAST))
      }
      JoinedQuery[L, R](updatedStmt, q.leftDecoder, q.rightDecoder, q.getLeftColumns, q.getRightColumns, q.dialect)
    }
  }

  /** Implement map on JoinedQuery
    * 当投影为 tuple 时，返回 NamedTuple 类型
    */
  def mapJoinedImpl[L <: Product: Type, R <: Product: Type, T: Type](
    queryExpr: Expr[JoinedQuery[L, R]],
    projectionExpr: Expr[(L, R) => T]
  )(using Quotes): Expr[MappedQuery[?]] = {
    import quotes.reflect.*

    val leftSchema = readSchema[L]
    val rightSchema = readSchema[R]

    // Parse projection to get field names from both tables (both db and scala names)
    val projectionInfo = parseJoinProjectionWithScalaNames[L, R, T](projectionExpr, leftSchema, rightSchema)
    val fieldNames = projectionInfo.dbNames
    val scalaNames = projectionInfo.scalaNames
    val fieldNamesExpr = Expr(fieldNames)

    // 检查是否是 tuple 投影（多个字段）
    if scalaNames.length > 1 then
      // 构造 NamedTuple 类型
      buildNamedTupleResultJoined[L, R, T](queryExpr, fieldNamesExpr, scalaNames)
    else
      // 单字段投影，直接返回原类型
      val decoder = Expr.summon[Decoder[T]].getOrElse {
        report.errorAndAbort(s"No Decoder found for type ${Type.show[T]}")
      }
      '{
        val q = $queryExpr
        val stmt = q.getStmt
        val newStmt = stmt.copy(columns = $fieldNamesExpr.map(c => ExprColumn(ColumnRef(c))))
        MappedQuery.fromStmt[T](
          newStmt,
          $decoder,
          q.dialect
        )
      }
  }

  /** 构建 NamedTuple 结果的辅助方法 (JoinedQuery 版本) */
  private def buildNamedTupleResultJoined[L <: Product: Type, R <: Product: Type, T: Type](
    queryExpr: Expr[JoinedQuery[L, R]],
    fieldNamesExpr: Expr[List[String]],
    scalaNames: List[String]
  )(using Quotes): Expr[MappedQuery[?]] = {
    import quotes.reflect.*

    // 从 T 类型获取值类型
    val tTypeRepr = TypeRepr.of[T]

    // 构造 NamedTuple 类型: NamedTuple[("name", "total", ...), (String, Int, ...)]
    val namesType = buildLiteralTupleType(scalaNames)
    val valuesType = tTypeRepr

    val namedTupleType = TypeRepr.of[scala.NamedTuple.NamedTuple].appliedTo(List(namesType, valuesType))

    namedTupleType.asType match {
      case '[nt] =>
        val decoder = Expr.summon[Decoder[nt]].getOrElse {
          report.errorAndAbort(s"No Decoder found for NamedTuple type ${namedTupleType.show}")
        }
        '{
          val q = $queryExpr
          val stmt = q.getStmt
          val newStmt = stmt.copy(columns = $fieldNamesExpr.map(c => ExprColumn(ColumnRef(c))))
          MappedQuery.fromStmt[nt](
            newStmt,
            $decoder,
            q.dialect
          )
        }
    }
  }

  /** Parse projection fields from JOIN with both db and scala names */
  private def parseJoinProjectionWithScalaNames[L: Type, R: Type, T: Type](
    projectionExpr: Expr[(L, R) => T],
    leftSchema: TableSchemaInfo,
    rightSchema: TableSchemaInfo
  )(using Quotes): ProjectionInfo = {
    import quotes.reflect.*

    val unwrapped = unwrap(projectionExpr.asTerm)
    unwrapped match {
      case Lambda(params, body) if params.length == 2 =>
        val leftParam = params(0).name
        val rightParam = params(1).name
        parseJoinProjectionBodyWithScalaNames(body, leftParam, rightParam, leftSchema, rightSchema)
      case _ =>
        report.errorAndAbort("Projection must be a lambda with 2 parameters")
    }
  }

  /** Parse projection body with both db and scala names */
  private def parseJoinProjectionBodyWithScalaNames(using Quotes)(
    body: quotes.reflect.Term,
    leftParam: String,
    rightParam: String,
    leftSchema: TableSchemaInfo,
    rightSchema: TableSchemaInfo
  ): ProjectionInfo = {
    import quotes.reflect.*

    body match {
      // Single field: l.name or r.total
      case Select(Ident(paramName), fieldName) if paramName == leftParam =>
        val dbName = leftSchema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
        ProjectionInfo(List(dbName), List(fieldName))

      case Select(Ident(paramName), fieldName) if paramName == rightParam =>
        val dbName = rightSchema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
        ProjectionInfo(List(dbName), List(fieldName))

      // Tuple: (l.name, r.total)
      case Apply(TypeApply(Select(Ident("Tuple2"), "apply"), _), args) =>
        val infos = args.map { arg =>
          parseJoinProjectionBodyWithScalaNames(arg, leftParam, rightParam, leftSchema, rightSchema)
        }
        ProjectionInfo(infos.flatMap(_.dbNames), infos.flatMap(_.scalaNames))

      case Apply(tupleApply, args) if tupleApply.symbol.fullName.contains("Tuple") =>
        val infos = args.map { arg =>
          parseJoinProjectionBodyWithScalaNames(arg, leftParam, rightParam, leftSchema, rightSchema)
        }
        ProjectionInfo(infos.flatMap(_.dbNames), infos.flatMap(_.scalaNames))

      case _ =>
        report.errorAndAbort(s"Unsupported projection: ${body.show}")
    }
  }

  /** Implement sortBy on JoinedQuery */
  def sortByJoinedImpl[L <: Product: Type, R <: Product: Type, T: Type](
    queryExpr: Expr[JoinedQuery[L, R]],
    sortExpr: Expr[(L, R) => T],
    descending: Expr[Boolean],
    nullsHandling: Expr[SortNulls]
  )(using Quotes): Expr[SortedQuery[(L, R)]] = {
    import quotes.reflect.*

    val leftSchema = readSchema[L]
    val rightSchema = readSchema[R]

    // Parse sort field
    val fieldName = parseJoinSortField[L, R, T](sortExpr, leftSchema, rightSchema)

    '{
      val q = $queryExpr
      val stmt = q.getStmt
      val orderBy = OrderByClause(
        ColumnRef(${ Expr(fieldName) }),
        if $descending then SortDirection.Desc else SortDirection.Asc,
        $nullsHandling match {
          case SortNulls.NullsFirst => NullsHandling.NullsFirst
          case SortNulls.NullsLast => NullsHandling.NullsLast
          case SortNulls.Default => NullsHandling.Default
        }
      )
      SortedQuery[(L, R)](stmt.copy(orderBy = stmt.orderBy :+ orderBy), q.decoder, q.dialect)
    }
  }

  /** Parse sort field from JOIN */
  private def parseJoinSortField[L: Type, R: Type, T: Type](
    sortExpr: Expr[(L, R) => T],
    leftSchema: TableSchemaInfo,
    rightSchema: TableSchemaInfo
  )(using Quotes): String = {
    import quotes.reflect.*

    val unwrapped = unwrap(sortExpr.asTerm)
    unwrapped match {
      case Lambda(params, body) if params.length == 2 =>
        val leftParam = params(0).name
        val rightParam = params(1).name
        body match {
          case Select(Ident(paramName), fieldName) if paramName == leftParam =>
            leftSchema.columns.find(_.scalaName == fieldName)
              .map(_.dbName)
              .getOrElse(toSnakeCase(fieldName))

          case Select(Ident(paramName), fieldName) if paramName == rightParam =>
            rightSchema.columns.find(_.scalaName == fieldName)
              .map(_.dbName)
              .getOrElse(toSnakeCase(fieldName))

          case _ =>
            report.errorAndAbort(s"Expected field reference for sorting, got: ${body.show}")
        }
      case _ =>
        report.errorAndAbort("Sort expression must be a lambda with 2 parameters")
    }
  }

  // ========== UPSERT (ON CONFLICT) Implementations ==========

  import sorm.action.{InsertActionWithConflict}

  /** Implement onConflict for UPSERT */
  def onConflictImpl[T <: Product: Type, D <: sorm.dialect.Dialect: Type](
    actionExpr: Expr[InsertAction[T, D]],
    conflictSelector: Expr[T => Any]
  )(using Quotes): Expr[InsertActionWithConflict[T, D]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val conflictColumns = parseConflictColumnsFields[T](conflictSelector, schema)

    '{
      val a = $actionExpr
      val stmt = a.getStmt
      InsertActionWithConflict[T, D](stmt, ${ Expr(conflictColumns) }, a.dialect)
    }
  }

  /** Implement doUpdate for UPSERT */
  def doUpdateImpl[T <: Product: Type, D <: sorm.dialect.Dialect: Type](
    actionExpr: Expr[InsertActionWithConflict[T, D]],
    updateExpr: Expr[T => T]
  )(using Quotes): Expr[InsertAction[T, D]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val assignments = parseCopyAssignmentsToAST[T](updateExpr, schema)

    if assignments.isEmpty then
      report.errorAndAbort("doUpdate requires at least one field assignment in copy()")

    '{
      val a = $actionExpr
      val stmt = a.getStmt
      val conflictColumns = a.getConflictColumns
      val newStmt = stmt.copy(
        upsert = Some(UpsertClause.OnConflict(
          conflictColumns = conflictColumns,
          action = ConflictAction.DoUpdate(${ Expr.ofList(assignments.map { case (name, valExpr) =>
            '{ (${ Expr(name) }, $valExpr) }
          }) })
        ))
      )
      InsertAction[T, D](newStmt, a.dialect)
    }
  }

  /** Implement doNothing for UPSERT */
  def doNothingImpl[T <: Product: Type, D <: sorm.dialect.Dialect: Type](
    actionExpr: Expr[InsertActionWithConflict[T, D]]
  )(using Quotes): Expr[InsertAction[T, D]] = {
    import quotes.reflect.*

    '{
      val a = $actionExpr
      val stmt = a.getStmt
      val conflictColumns = a.getConflictColumns
      val newStmt = stmt.copy(
        upsert = Some(UpsertClause.OnConflict(
          conflictColumns = conflictColumns,
          action = ConflictAction.DoNothing
        ))
      )
      InsertAction[T, D](newStmt, a.dialect)
    }
  }

  /** Implement onDuplicateKeyUpdate for MySQL UPSERT */
  def onDuplicateKeyUpdateImpl[T <: Product: Type, D <: sorm.dialect.Dialect: Type](
    actionExpr: Expr[InsertAction[T, D]],
    updateExpr: Expr[T => T]
  )(using Quotes): Expr[InsertAction[T, D]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val assignments = parseCopyAssignmentsToAST[T](updateExpr, schema)

    if assignments.isEmpty then
      report.errorAndAbort("onDuplicateKeyUpdate requires at least one field assignment in copy()")

    '{
      val a = $actionExpr
      val stmt = a.getStmt
      val newStmt = stmt.copy(
        upsert = Some(UpsertClause.OnDuplicateKeyUpdate(
          assignments = ${ Expr.ofList(assignments.map { case (name, valExpr) =>
            '{ (${ Expr(name) }, $valExpr) }
          }) }
        ))
      )
      InsertAction[T, D](newStmt, a.dialect)
    }
  }

  /** Parse conflict columns from lambda (e.g., u => u.card_id or u => (u.card_id, u.age)) */
  private def parseConflictColumnsFields[T: Type](
    expr: Expr[T => Any],
    schema: TableSchemaInfo
  )(using Quotes): List[String] = {
    import quotes.reflect.*

    val unwrapped = unwrap(expr.asTerm)
    extractLambda(unwrapped) match {
      case Some((paramName, body)) =>
        parseConflictColumnsBody(body, paramName, schema)
      case None =>
        report.errorAndAbort(s"Cannot parse conflict selector: ${expr.asTerm.show}")
    }
  }

  private def parseConflictColumnsBody(using Quotes)(
    body: quotes.reflect.Term,
    paramName: String,
    schema: TableSchemaInfo
  ): List[String] = {
    import quotes.reflect.*

    body match {
      // Single field: u => u.card_id
      case Select(Ident(name), fieldName) if name == paramName =>
        val dbName = schema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
        List(dbName)

      // Tuple: u => (u.card_id, u.age)
      case Apply(TypeApply(Select(_, "apply"), _), args) =>
        args.map {
          case Select(Ident(name), fieldName) if name == paramName =>
            schema.columns.find(_.scalaName == fieldName)
              .map(_.dbName)
              .getOrElse(toSnakeCase(fieldName))
          case other =>
            report.errorAndAbort(s"Cannot parse conflict column: ${other.show}")
        }

      case _ =>
        report.errorAndAbort(s"Cannot parse conflict columns: ${body.show}")
    }
  }
}
