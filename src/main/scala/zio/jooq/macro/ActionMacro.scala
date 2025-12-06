package zio.jooq.`macro`

import scala.quoted.*
import org.jooq.{DSLContext, Field, Record, ResultQuery, Query => JooqBaseQuery, InsertSetStep, InsertSetMoreStep, InsertValuesStepN, InsertOnDuplicateSetStep, InsertOnDuplicateSetMoreStep}
import org.jooq.impl.DSL
import zio.jooq.wrapper.{JooqQuery, JooqAction, JooqActionReturning}
import zio.jooq.codec.{Decoder, Encoder}
import zio.jooq.annotation.{table, column, autoIncrement}

object ActionMacro {

  /** Implement insert */
  def insertImpl[T <: Product: Type](
    queryExpr: Expr[JooqQuery[T]],
    valueExpr: Expr[T]
  )(using Quotes): Expr[JooqAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    // Filter out auto-increment columns for insert
    val columns = schema.columns.filterNot(_.isAutoIncrement)

    '{
      val q = $queryExpr
      val value = $valueExpr
      val actionBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
        ${
          // Generate field assignments - only for non-auto-increment columns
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

          '{
            val fieldsAndValues = ${ Expr.ofList(assignments) }
            var insertQuery: InsertSetMoreStep[org.jooq.Record] = null
            fieldsAndValues.foreach { case (fieldName, fieldValue) =>
              val field: Field[Object] = DSL.field(DSL.name(fieldName))
              if (insertQuery == null) {
                insertQuery = dsl.insertInto(tbl).set[Object](field, fieldValue.asInstanceOf[Object])
              } else {
                insertQuery = insertQuery.set[Object](field, fieldValue.asInstanceOf[Object])
              }
            }
            insertQuery.asInstanceOf[JooqBaseQuery]
          }
        }
      }
      JooqAction[T](actionBuilder, q.getDialect, ${ Expr(tableName) })
    }
  }

  /** Implement batch insert - single SQL with multiple values */
  def insertAllImpl[T <: Product: Type](
    queryExpr: Expr[JooqQuery[T]],
    valuesExpr: Expr[Iterable[T]]
  )(using Quotes): Expr[JooqAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    // Filter out auto-increment columns for batch insert
    val columns = schema.columns.filterNot(_.isAutoIncrement)
    val columnNames = columns.map(_.dbName)
    val scalaFieldNames = columns.map(_.scalaName)

    // Build value extractors for each field
    val fieldExtractors: List[Expr[T => Any]] = columns.zipWithIndex.map { case (col, _) =>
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
      val q = $queryExpr
      val values = $valuesExpr
      val extractors: List[T => Any] = ${ Expr.ofList(fieldExtractors) }
      val colNames: List[String] = ${ Expr.ofList(columnNames.map(Expr(_))) }

      val valuesList = values.toList
      if (valuesList.isEmpty) {
        // Return a no-op action for empty list
        JooqAction.noOp[T](q.getDialect, ${ Expr(tableName) })
      } else {
        val actionBuilder = (dsl: DSLContext) => {
          val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
          val fields: Array[Field[Any]] = colNames.map(n => DSL.field(DSL.name(n)).asInstanceOf[Field[Any]]).toArray
          var insertQuery: InsertValuesStepN[org.jooq.Record] = dsl.insertInto(tbl, fields*)

          valuesList.foreach { v =>
            val rowValues: Array[Any] = extractors.map(_(v)).toArray
            insertQuery = insertQuery.values(rowValues*)
          }

          insertQuery.asInstanceOf[JooqBaseQuery]
        }
        JooqAction[T](actionBuilder, q.getDialect, ${ Expr(tableName) })
      }
    }
  }

  /** Implement upsert - INSERT ... ON CONFLICT/ON DUPLICATE KEY */
  def upsertImpl[T <: Product: Type, K](
    queryExpr: Expr[JooqQuery[T]],
    valueExpr: Expr[T],
    conflictKeysExpr: Expr[T => K],
    updateFieldsExpr: Expr[Seq[T => Any]]
  )(using Quotes): Expr[JooqAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    val columns = schema.columns.filterNot(_.isAutoIncrement)

    // Extract conflict key field names
    val conflictFieldNames = extractFieldNames[T, K](conflictKeysExpr, schema)

    // Extract update field names
    val updateFieldNames = extractUpdateFieldNames[T](updateFieldsExpr, schema)

    // Build value extractors
    val fieldExtractors: List[Expr[(String, T => Any)]] = columns.map { col =>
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
          '{ (${ Expr(col.dbName) }, (v: T) => $encoder.encode(${ Select('{ v }.asTerm, fieldSym).asExprOf[ft] })) }
      }
    }

    '{
      val q = $queryExpr
      val value = $valueExpr
      val extractors: List[(String, T => Any)] = ${ Expr.ofList(fieldExtractors) }
      val conflictKeys: List[String] = ${ Expr.ofList(conflictFieldNames.map(Expr(_))) }
      val updateFields: List[String] = ${ Expr.ofList(updateFieldNames.map(Expr(_))) }

      val actionBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(${ Expr(tableName) }))

        // Build INSERT part
        var insertQuery: InsertSetMoreStep[org.jooq.Record] = null
        extractors.foreach { case (fieldName, extractor) =>
          val field = DSL.field(DSL.name(fieldName))
          val fieldValue = extractor(value)
          if (insertQuery == null) {
            insertQuery = dsl.insertInto(tbl).set(field, fieldValue)
          } else {
            insertQuery = insertQuery.set(field, fieldValue)
          }
        }

        // Build ON CONFLICT/ON DUPLICATE KEY part
        val conflictFieldsArr = conflictKeys.map(k => DSL.field(DSL.name(k))).toArray

        // Use onConflict for all dialects (jOOQ handles dialect-specific translation)
        var upsertQuery: InsertOnDuplicateSetMoreStep[org.jooq.Record] = null
        val onConflict = insertQuery.onConflict(conflictFieldsArr*).doUpdate()

        updateFields.foreach { fieldName =>
          val field: Field[Object] = DSL.field(DSL.name(fieldName)).asInstanceOf[Field[Object]]
          // Use excluded() for the value from the conflicting row
          val excludedField: Field[Object] = DSL.field(DSL.name("excluded", fieldName)).asInstanceOf[Field[Object]]
          if (upsertQuery == null) {
            upsertQuery = onConflict.set[Object](field, excludedField)
          } else {
            upsertQuery = upsertQuery.set[Object](field, excludedField)
          }
        }

        upsertQuery.asInstanceOf[JooqBaseQuery]
      }
      JooqAction[T](actionBuilder, q.getDialect, ${ Expr(tableName) })
    }
  }

  /** Implement batch upsert - single SQL with multiple values and ON CONFLICT */
  def upsertAllImpl[T <: Product: Type, K](
    queryExpr: Expr[JooqQuery[T]],
    valuesExpr: Expr[Iterable[T]],
    conflictKeysExpr: Expr[T => K],
    updateFieldsExpr: Expr[Seq[T => Any]]
  )(using Quotes): Expr[JooqAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName
    val columns = schema.columns.filterNot(_.isAutoIncrement)
    val columnNames = columns.map(_.dbName)

    // Extract conflict key field names
    val conflictFieldNames = extractFieldNames[T, K](conflictKeysExpr, schema)

    // Extract update field names
    val updateFieldNames = extractUpdateFieldNames[T](updateFieldsExpr, schema)

    // Build value extractors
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
      val q = $queryExpr
      val values = $valuesExpr
      val extractors: List[T => Any] = ${ Expr.ofList(fieldExtractors) }
      val colNames: List[String] = ${ Expr.ofList(columnNames.map(Expr(_))) }
      val conflictKeys: List[String] = ${ Expr.ofList(conflictFieldNames.map(Expr(_))) }
      val updateFields: List[String] = ${ Expr.ofList(updateFieldNames.map(Expr(_))) }

      val valuesList = values.toList
      if (valuesList.isEmpty) {
        JooqAction.noOp[T](q.getDialect, ${ Expr(tableName) })
      } else {
        val actionBuilder = (dsl: DSLContext) => {
          val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
          val fields: Array[Field[Any]] = colNames.map(n => DSL.field(DSL.name(n)).asInstanceOf[Field[Any]]).toArray

          var insertQuery: InsertValuesStepN[org.jooq.Record] = dsl.insertInto(tbl, fields*)

          valuesList.foreach { v =>
            val rowValues: Array[Any] = extractors.map(_(v)).toArray
            insertQuery = insertQuery.values(rowValues*)
          }

          // Build ON CONFLICT part
          val conflictFieldsArr = conflictKeys.map(k => DSL.field(DSL.name(k))).toArray
          var upsertQuery: InsertOnDuplicateSetMoreStep[org.jooq.Record] = null
          val onConflict = insertQuery.onConflict(conflictFieldsArr*).doUpdate()

          updateFields.foreach { fieldName =>
            val field: Field[Object] = DSL.field(DSL.name(fieldName)).asInstanceOf[Field[Object]]
            val excludedField: Field[Object] = DSL.field(DSL.name("excluded", fieldName)).asInstanceOf[Field[Object]]
            if (upsertQuery == null) {
              upsertQuery = onConflict.set[Object](field, excludedField)
            } else {
              upsertQuery = upsertQuery.set[Object](field, excludedField)
            }
          }

          upsertQuery.asInstanceOf[JooqBaseQuery]
        }
        JooqAction[T](actionBuilder, q.getDialect, ${ Expr(tableName) })
      }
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

    // In Scala 3, annotations on case class parameters are on the constructor params, not case fields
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

  /** Extract field names from a lambda like _.field or (_.f1, _.f2) */
  private def extractFieldNames[T: Type, K](
    expr: Expr[T => K],
    schema: TableSchemaInfo
  )(using Quotes): List[String] = {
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

    def extractFields(body: Term, paramName: String): List[String] = body match {
      // Single field: _.field
      case Select(Ident(name), field) if name == paramName =>
        val dbName = schema.columns.find(_.scalaName == field)
          .map(_.dbName)
          .getOrElse(toSnakeCase(field))
        List(dbName)

      // Tuple: (_.f1, _.f2, ...)
      case Apply(TypeApply(Select(_, "apply"), _), args) =>
        args.flatMap {
          case Select(Ident(name), field) if name == paramName =>
            val dbName = schema.columns.find(_.scalaName == field)
              .map(_.dbName)
              .getOrElse(toSnakeCase(field))
            Some(dbName)
          case _ => None
        }

      case _ =>
        report.errorAndAbort(s"Cannot extract field names from: ${body.show}")
    }

    val unwrapped = unwrap(expr.asTerm)
    extractLambda(unwrapped) match {
      case Some((paramName, body)) => extractFields(body, paramName)
      case None => report.errorAndAbort(s"Cannot parse expression: ${expr.asTerm.show}")
    }
  }

  /** Extract field names from Seq[T => Any] for update fields */
  private def extractUpdateFieldNames[T: Type](
    expr: Expr[Seq[T => Any]],
    schema: TableSchemaInfo
  )(using Quotes): List[String] = {
    import quotes.reflect.*

    def unwrap(term: Term): Term = term match {
      case Inlined(_, _, inner) => unwrap(inner)
      case other => other
    }

    def extractLambdaField(term: Term): Option[String] = {
      val unwrapped = unwrap(term)
      unwrapped match {
        case Block(List(DefDef(_, List(List(valDef: ValDef)), _, Some(body))), _) =>
          body match {
            case Select(Ident(name), field) if name == valDef.name =>
              val dbName = schema.columns.find(_.scalaName == field)
                .map(_.dbName)
                .getOrElse(toSnakeCase(field))
              Some(dbName)
            case _ => None
          }
        case Lambda(List(valDef: ValDef), body) =>
          body match {
            case Select(Ident(name), field) if name == valDef.name =>
              val dbName = schema.columns.find(_.scalaName == field)
                .map(_.dbName)
                .getOrElse(toSnakeCase(field))
              Some(dbName)
            case _ => None
          }
        case _ => None
      }
    }

    val unwrapped = unwrap(expr.asTerm)
    unwrapped match {
      // Seq(_.f1, _.f2, ...)
      case Apply(TypeApply(Select(_, "apply"), _), args) =>
        args.flatMap(extractLambdaField)
      // Varargs: directly list of lambdas
      case Typed(Repeated(elems, _), _) =>
        elems.flatMap(extractLambdaField)
      case _ =>
        report.errorAndAbort(s"Cannot parse update fields: ${expr.asTerm.show}")
    }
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
