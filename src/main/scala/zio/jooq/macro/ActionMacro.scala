package zio.jooq.`macro`

import scala.quoted.*
import org.jooq.{DSLContext, Record, ResultQuery, Query => JooqBaseQuery, InsertSetStep, InsertSetMoreStep}
import org.jooq.impl.DSL
import zio.jooq.wrapper.{JooqQuery, JooqAction, JooqActionReturning}
import zio.jooq.codec.{Decoder, Encoder}
import zio.jooq.annotation.{table, column}

object ActionMacro {

  /** Implement insert */
  def insertImpl[T <: Product: Type](
    queryExpr: Expr[JooqQuery[T]],
    valueExpr: Expr[T]
  )(using Quotes): Expr[JooqAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    val columns = schema.columns

    '{
      val q = $queryExpr
      val value = $valueExpr
      val actionBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
        ${
          // Generate field assignments
          val assignments: List[Expr[(String, Any)]] = columns.zipWithIndex.map { case (col, idx) =>
            val dbName = col.dbName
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

          '{
            val fieldsAndValues = ${ Expr.ofList(assignments) }
            var insertQuery: InsertSetMoreStep[org.jooq.Record] = null
            fieldsAndValues.foreach { case (fieldName, fieldValue) =>
              val field = DSL.field(DSL.name(fieldName))
              if (insertQuery == null) {
                insertQuery = dsl.insertInto(tbl).set(field, fieldValue)
              } else {
                insertQuery = insertQuery.set(field, fieldValue)
              }
            }
            insertQuery.asInstanceOf[JooqBaseQuery]
          }
        }
      }
      JooqAction[T](actionBuilder, q.getDialect, ${ Expr(tableName) })
    }
  }

  /** Implement update */
  def updateImpl[T <: Product: Type](
    queryExpr: Expr[JooqQuery[T]],
    assignmentExpr: Expr[T => (Any, Any)]
  )(using Quotes): Expr[JooqAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName

    // Parse the assignment expression
    val (fieldName, valueExpr) = parseAssignment[T](assignmentExpr, schema)

    '{
      val q = $queryExpr
      val actionBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
        dsl.update(tbl)
           .set(DSL.field(DSL.name(${ Expr(fieldName) })), $valueExpr)
           .asInstanceOf[JooqBaseQuery]
      }
      JooqAction[T](actionBuilder, q.getDialect, ${ Expr(tableName) })
    }
  }

  /** Implement delete */
  def deleteImpl[T <: Product: Type](queryExpr: Expr[JooqQuery[T]])(using Quotes): Expr[JooqAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName

    '{
      val q = $queryExpr
      val actionBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
        dsl.deleteFrom(tbl).asInstanceOf[JooqBaseQuery]
      }
      JooqAction[T](actionBuilder, q.getDialect, ${ Expr(tableName) })
    }
  }

  /** Implement returningGenerated */
  def returningImpl[T <: Product: Type, R: Type](
    actionExpr: Expr[JooqAction[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[JooqActionReturning[R]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr, schema)

    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }

    '{
      val a = $actionExpr
      val actionBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(a.getTableName))
        dsl.insertInto(tbl)
           .defaultValues()
           .returningResult(DSL.field(DSL.name(${ Expr(fieldName) })))
           .asInstanceOf[ResultQuery[Record]]
      }
      JooqActionReturning[R](actionBuilder, $decoder, a.getDialect)
    }
  }

  // ========== Helper Methods ==========

  private case class TableSchemaInfo(tableName: String, columns: List[ColumnSchemaInfo])
  private case class ColumnSchemaInfo(scalaName: String, dbName: String)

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

  private def parseAssignment[T: Type](
    expr: Expr[T => (Any, Any)],
    schema: TableSchemaInfo
  )(using Quotes): (String, Expr[Any]) = {
    import quotes.reflect.*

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
        parseAssignmentBody(body, paramName, schema)
      case None =>
        report.errorAndAbort(s"Cannot parse assignment: ${expr.asTerm.show}")
    }
  }

  private def parseAssignmentBody(using Quotes)(body: quotes.reflect.Term, paramName: String, schema: TableSchemaInfo): (String, Expr[Any]) = {
    import quotes.reflect.*

    body match {
      // (_.field, value) or (_.field -> value)
      case Apply(TypeApply(Select(_, "apply"), _), List(left, right)) =>
        val fieldName = left match {
          case Select(Ident(name), field) if name == paramName =>
            schema.columns.find(_.scalaName == field)
              .map(_.dbName)
              .getOrElse(toSnakeCase(field))
          case _ => report.errorAndAbort(s"Cannot extract field: ${left.show}")
        }
        val value = extractValue(right)
        (fieldName, value)

      // _.field -> value (ArrowAssoc)
      case Apply(Select(Apply(_, List(left)), "->"), List(right)) =>
        val fieldName = left match {
          case Select(Ident(name), field) if name == paramName =>
            schema.columns.find(_.scalaName == field)
              .map(_.dbName)
              .getOrElse(toSnakeCase(field))
          case _ => report.errorAndAbort(s"Cannot extract field: ${left.show}")
        }
        val value = extractValue(right)
        (fieldName, value)

      case _ =>
        report.errorAndAbort(s"Cannot parse assignment body: ${body.show}")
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
      case Apply(TypeApply(Select(_, "lift"), _), List(value)) =>
        value.asExpr
      case _ =>
        term.asExpr
    }
  }

  private def extractFieldName[T: Type, R: Type](
    expr: Expr[T => R],
    schema: TableSchemaInfo
  )(using Quotes): String = {
    import quotes.reflect.*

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
            report.errorAndAbort(s"Cannot extract field name: ${body.show}")
        }
      case None =>
        report.errorAndAbort(s"Cannot parse expression: ${expr.asTerm.show}")
    }
  }

  private def toSnakeCase(name: String): String =
    name.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase
}
