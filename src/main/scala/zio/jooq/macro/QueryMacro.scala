package zio.jooq.`macro`

import scala.quoted.*
import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect, Field, Condition, SelectConditionStep, SelectWhereStep}
import org.jooq.impl.DSL
import zio.jooq.dsl.Query
import zio.jooq.wrapper.{JooqQuery, JooqAction, JooqActionReturning}
import zio.jooq.codec.{Decoder, Encoder}
import zio.jooq.annotation.{table, column}

object QueryMacro {

  /** Implement query[T] - generates base SELECT query */
  def queryImpl[T <: Product: Type](queryExpr: Expr[Query])(using Quotes): Expr[JooqQuery[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    val columnNames = schema.columns.map(_.dbName)

    // Get decoder for T
    val decoder = Expr.summon[Decoder[T]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[T]}")
    }

    '{
      val dialect = $queryExpr.dialect
      val queryBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
        val fields = ${ Expr.ofList(columnNames.map(n => '{ DSL.field(DSL.name(${ Expr(n) })) })) }
        dsl.select(fields*).from(tbl).asInstanceOf[ResultQuery[Record]]
      }
      new JooqQuery[T](queryBuilder, $decoder, dialect)
    }
  }

  /** Implement filter - adds WHERE clause */
  def filterImpl[T: Type](
    queryExpr: Expr[JooqQuery[T]],
    predicateExpr: Expr[T => Boolean]
  )(using Quotes): Expr[JooqQuery[T]] = {
    import quotes.reflect.*

    // Parse the predicate lambda
    val conditionBuilder = parseCondition[T](predicateExpr)

    '{
      val q = $queryExpr
      val originalBuilder = q.getQueryBuilder
      val newBuilder = (dsl: DSLContext) => {
        val baseQuery = originalBuilder(dsl)
        // Cast to SelectConditionStep to add where clause
        baseQuery match {
          case selectQuery: org.jooq.SelectWhereStep[?] =>
            selectQuery.where($conditionBuilder(dsl)).asInstanceOf[ResultQuery[Record]]
          case selectCond: org.jooq.SelectConditionStep[?] =>
            selectCond.and($conditionBuilder(dsl)).asInstanceOf[ResultQuery[Record]]
          case _ =>
            baseQuery
        }
      }
      new JooqQuery[T](newBuilder, q.getDecoder, q.getDialect)
    }
  }

  /** Implement map - projection */
  def mapImpl[T: Type, R: Type](
    queryExpr: Expr[JooqQuery[T]],
    projectionExpr: Expr[T => R]
  )(using Quotes): Expr[JooqQuery[R]] = {
    import quotes.reflect.*

    // Get decoder for R
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }

    // Parse projection to get field list
    val (fieldsBuilder, _) = parseProjection[T, R](projectionExpr)

    '{
      val q = $queryExpr
      val newBuilder = (dsl: DSLContext) => {
        val schema = ${ schemaExpr[T] }
        val tbl = DSL.table(DSL.name(schema.tableName))
        val selectedFields = $fieldsBuilder(dsl)
        dsl.select(selectedFields*).from(tbl).asInstanceOf[ResultQuery[Record]]
      }
      new JooqQuery[R](newBuilder, $decoder, q.getDialect)
    }
  }

  /** Implement sortBy */
  def sortByImpl[T: Type, R: Type](
    queryExpr: Expr[JooqQuery[T]],
    orderExpr: Expr[T => R]
  )(using Quotes): Expr[JooqQuery[T]] = {
    import quotes.reflect.*

    val fieldName = extractFieldName[T, R](orderExpr)

    '{
      val q = $queryExpr
      val originalBuilder = q.getQueryBuilder
      val newBuilder = (dsl: DSLContext) => {
        val baseQuery = originalBuilder(dsl)
        baseQuery match {
          case selectQuery: org.jooq.SelectOrderByStep[?] =>
            selectQuery.orderBy(DSL.field(DSL.name(${ Expr(fieldName) }))).asInstanceOf[ResultQuery[Record]]
          case _ =>
            baseQuery
        }
      }
      new JooqQuery[T](newBuilder, q.getDecoder, q.getDialect)
    }
  }

  /** Implement take (LIMIT) */
  def takeImpl[T: Type](
    queryExpr: Expr[JooqQuery[T]],
    nExpr: Expr[Int]
  )(using Quotes): Expr[JooqQuery[T]] = {
    '{
      val q = $queryExpr
      val originalBuilder = q.getQueryBuilder
      val newBuilder = (dsl: DSLContext) => {
        val baseQuery = originalBuilder(dsl)
        baseQuery match {
          case selectQuery: org.jooq.SelectLimitStep[?] =>
            selectQuery.limit($nExpr).asInstanceOf[ResultQuery[Record]]
          case _ =>
            baseQuery
        }
      }
      new JooqQuery[T](newBuilder, q.getDecoder, q.getDialect)
    }
  }

  /** Implement drop (OFFSET) */
  def dropImpl[T: Type](
    queryExpr: Expr[JooqQuery[T]],
    nExpr: Expr[Int]
  )(using Quotes): Expr[JooqQuery[T]] = {
    '{
      val q = $queryExpr
      val originalBuilder = q.getQueryBuilder
      val newBuilder = (dsl: DSLContext) => {
        val baseQuery = originalBuilder(dsl)
        baseQuery match {
          case selectQuery: org.jooq.SelectLimitStep[?] =>
            selectQuery.offset($nExpr).asInstanceOf[ResultQuery[Record]]
          case _ =>
            baseQuery
        }
      }
      new JooqQuery[T](newBuilder, q.getDecoder, q.getDialect)
    }
  }

  /** Implement distinct */
  def distinctImpl[T: Type](queryExpr: Expr[JooqQuery[T]])(using Quotes): Expr[JooqQuery[T]] = {
    '{
      val q = $queryExpr
      val schema = ${ schemaExpr[T] }
      val newBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(schema.tableName))
        val fields = schema.columnNames.map(n => DSL.field(DSL.name(n)))
        dsl.selectDistinct(fields*).from(tbl).asInstanceOf[ResultQuery[Record]]
      }
      new JooqQuery[T](newBuilder, q.getDecoder, q.getDialect)
    }
  }

  // ========== Helper Methods ==========

  private case class TableSchemaInfo(tableName: String, columns: List[ColumnSchemaInfo]) {
    def columnNames: List[String] = columns.map(_.dbName)
  }
  private case class ColumnSchemaInfo(scalaName: String, dbName: String)

  /** Generate schema expression for runtime use */
  private def schemaExpr[T: Type](using Quotes): Expr[TableSchema] = {
    val schema = readSchema[T]
    '{
      TableSchema(
        ${ Expr(schema.tableName) },
        ${ Expr(schema.columns.map(_.dbName)) }
      )
    }
  }

  /** Read schema information from type T */
  private def readSchema[T: Type](using Quotes): TableSchemaInfo = {
    import quotes.reflect.*

    val sym = TypeRepr.of[T].typeSymbol

    if !sym.flags.is(Flags.Case) then
      report.errorAndAbort(s"${sym.name} must be a case class")

    val tableName = sym.annotations.collectFirst {
      case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
        if tpt.tpe =:= TypeRepr.of[table] => name
    }.getOrElse(toSnakeCase(sym.name))

    // In Scala 3, annotations on case class parameters are on the constructor params, not case fields
    val constructorParams = sym.primaryConstructor.paramSymss.flatten

    val columns = constructorParams.map { param =>
      val colName = param.annotations.collectFirst {
        case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
          if tpt.tpe =:= TypeRepr.of[column] => name
      }.getOrElse(toSnakeCase(param.name))

      ColumnSchemaInfo(param.name, colName)
    }

    TableSchemaInfo(tableName, columns)
  }

  /** Parse condition from predicate lambda */
  private def parseCondition[T: Type](predicateExpr: Expr[T => Boolean])(using Quotes): Expr[DSLContext => Condition] = {
    import quotes.reflect.*

    val schema = readSchema[T]

    // Helper to unwrap Inlined nodes
    def unwrap(term: Term): Term = term match {
      case Inlined(_, _, inner) => unwrap(inner)
      case other => other
    }

    // Helper to extract lambda parameter and body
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
      // x.field > value
      case Apply(Select(left, op), List(right)) if isComparisonOp(op) =>
        val fieldName = extractFieldFromSelect(left, paramName, schema)
        val valueExpr = extractValue(right)

        op match {
          case ">" =>
            '{ (dsl: DSLContext) =>
              DSL.field(DSL.name(${ Expr(fieldName) })).gt($valueExpr)
            }
          case ">=" =>
            '{ (dsl: DSLContext) =>
              DSL.field(DSL.name(${ Expr(fieldName) })).ge($valueExpr)
            }
          case "<" =>
            '{ (dsl: DSLContext) =>
              DSL.field(DSL.name(${ Expr(fieldName) })).lt($valueExpr)
            }
          case "<=" =>
            '{ (dsl: DSLContext) =>
              DSL.field(DSL.name(${ Expr(fieldName) })).le($valueExpr)
            }
          case "==" =>
            '{ (dsl: DSLContext) =>
              DSL.field(DSL.name(${ Expr(fieldName) })).equal($valueExpr)
            }
          case "!=" =>
            '{ (dsl: DSLContext) =>
              DSL.field(DSL.name(${ Expr(fieldName) })).notEqual($valueExpr)
            }
          case _ =>
            report.errorAndAbort(s"Unsupported operator: $op")
        }

      // x.field == value (through .equals)
      case Apply(Select(left, "equals"), List(right)) =>
        val fieldName = extractFieldFromSelect(left, paramName, schema)
        val valueExpr = extractValue(right)
        '{ (dsl: DSLContext) =>
          DSL.field(DSL.name(${ Expr(fieldName) })).equal($valueExpr)
        }

      // condition1 && condition2
      case Apply(Select(left, "&&"), List(right)) =>
        val leftCond = parseConditionBody(left, paramName, schema)
        val rightCond = parseConditionBody(right, paramName, schema)
        '{ (dsl: DSLContext) =>
          $leftCond(dsl).and($rightCond(dsl))
        }

      // condition1 || condition2
      case Apply(Select(left, "||"), List(right)) =>
        val leftCond = parseConditionBody(left, paramName, schema)
        val rightCond = parseConditionBody(right, paramName, schema)
        '{ (dsl: DSLContext) =>
          $leftCond(dsl).or($rightCond(dsl))
        }

      // !condition
      case Apply(Select(inner, "unary_!"), Nil) =>
        val innerCond = parseConditionBody(inner, paramName, schema)
        '{ (dsl: DSLContext) =>
          $innerCond(dsl).not()
        }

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
      // For lift(value) - extract the inner value
      case Apply(Apply(TypeApply(Select(_, "lift"), _), List(value)), _) =>
        value.asExpr
      case Apply(TypeApply(Select(_, "lift"), _), List(value)) =>
        value.asExpr
      // For runtime values
      case _ =>
        term.asExpr
    }
  }

  /** Parse projection to get field expressions */
  private def parseProjection[T: Type, R: Type](projectionExpr: Expr[T => R])(using Quotes): (Expr[DSLContext => Seq[Field[?]]], List[String]) = {
    import quotes.reflect.*

    val schema = readSchema[T]

    // Helper to unwrap Inlined nodes
    def unwrap(term: Term): Term = term match {
      case Inlined(_, _, inner) => unwrap(inner)
      case other => other
    }

    // Helper to extract lambda parameter and body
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
      // Single field: _.name
      case Select(Ident(name), fieldName) if name == paramName =>
        val dbName = schema.columns.find(_.scalaName == fieldName)
          .map(_.dbName)
          .getOrElse(toSnakeCase(fieldName))
        val expr = '{ (dsl: DSLContext) => Seq(DSL.field(DSL.name(${ Expr(dbName) }))) }
        (expr, List(dbName))

      // Tuple: (_.name, _.age)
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

  /** Extract field name from a simple field access expression */
  private def extractFieldName[T: Type, R: Type](expr: Expr[T => R])(using Quotes): String = {
    import quotes.reflect.*

    val schema = readSchema[T]

    // Helper to unwrap Inlined nodes
    def unwrap(term: Term): Term = term match {
      case Inlined(_, _, inner) => unwrap(inner)
      case other => other
    }

    // Helper to extract lambda parameter and body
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

  private def toSnakeCase(name: String): String =
    name.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase
}

/** Runtime schema info for use in generated code */
case class TableSchema(tableName: String, columnNames: List[String])
