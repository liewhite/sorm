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

      // Build field assignments at runtime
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

      // Build the insert query
      def buildInsertQuery(dsl: DSLContext): InsertSetMoreStep[org.jooq.Record] = {
        val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
        var insertQuery: InsertSetMoreStep[org.jooq.Record] = null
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

      JooqAction.insert[T](actionBuilder, returningBuilder, q.getDialect, ${ Expr(tableName) })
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

  /** Implement update using copy syntax
    *
    * Parses expressions like: u => u.copy(name = "newName", age = 30)
    * Generates: UPDATE table SET name = 'newName', age = 30 WHERE ...
    */
  def updateImpl[T <: Product: Type](
    queryExpr: Expr[JooqQuery[T]],
    copyExpr: Expr[T => T]
  )(using Quotes): Expr[JooqAction[T]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val tableName = schema.tableName

    // Parse the copy expression to extract field assignments
    val assignments = parseCopyAssignments[T](copyExpr, schema)

    if (assignments.isEmpty) {
      report.errorAndAbort("update requires at least one field assignment in copy()")
    }

    '{
      val q = $queryExpr
      val actionBuilder = (dsl: DSLContext) => {
        val tbl = DSL.table(DSL.name(${ Expr(tableName) }))
        ${
          // Generate chained .set() calls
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
            // Apply WHERE condition if present
            q.getWhereCondition match {
              case Some(condBuilder) => updateStep.where(condBuilder(dsl)).asInstanceOf[JooqBaseQuery]
              case None => updateStep.asInstanceOf[JooqBaseQuery]
            }
          }
        }
      }
      JooqAction[T](actionBuilder, q.getDialect, ${ Expr(tableName) })
    }
  }

  /** Parse copy() expression and extract field assignments
    *
    * Parses: u => u.copy(name = "value", age = 30)
    * Returns: List((db_column_name, valueExpr), ...)
    */
  private def parseCopyAssignments[T: Type](
    expr: Expr[T => T],
    schema: TableSchemaInfo
  )(using Quotes): List[(String, Expr[Any])] = {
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
        parseCopyBody(body, paramName, schema)
      case None =>
        report.errorAndAbort(s"Cannot parse update expression: ${expr.asTerm.show}")
    }
  }

  /** Parse copy method body and extract named arguments */
  private def parseCopyBody(using Quotes)(
    body: quotes.reflect.Term,
    paramName: String,
    schema: TableSchemaInfo
  ): List[(String, Expr[Any])] = {
    import quotes.reflect.*

    body match {
      // Standard copy call: x.copy(field1 = val1, field2 = val2)
      case Apply(Select(Ident(name), "copy"), args) if name == paramName =>
        extractNamedArgs(args, schema)

      // Copy with default args: x.copy$default$N applied
      case Apply(Apply(TypeApply(Select(Ident(name), "copy"), _), args), _) if name == paramName =>
        extractNamedArgs(args, schema)

      case Apply(Apply(Select(Ident(name), "copy"), args), _) if name == paramName =>
        extractNamedArgs(args, schema)

      // Handle inlined copy
      case Inlined(_, _, inner) =>
        parseCopyBody(inner, paramName, schema)

      case _ =>
        report.errorAndAbort(
          s"update expects copy syntax like: u => u.copy(field = value). Got: ${body.show}"
        )
    }
  }

  /** Extract named arguments from copy() call */
  private def extractNamedArgs(using Quotes)(
    args: List[quotes.reflect.Term],
    schema: TableSchemaInfo
  ): List[(String, Expr[Any])] = {
    import quotes.reflect.*

    // Get case class field names in order
    val fieldNames = schema.columns.map(_.scalaName)

    args.zipWithIndex.flatMap { case (arg, idx) =>
      arg match {
        // Named argument: NamedArg(name, value)
        case NamedArg(name, value) =>
          val dbName = schema.columns.find(_.scalaName == name)
            .map(_.dbName)
            .getOrElse(toSnakeCase(name))
          Some((dbName, extractValueWithEncoder(value, schema, name)))

        // Positional argument that is NOT a default placeholder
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

        // Default placeholder - skip
        case _ => None
      }
    }
  }

  /** Check if a term is a copy$default placeholder */
  private def isDefaultPlaceholder(using Quotes)(term: quotes.reflect.Term): Boolean = {
    import quotes.reflect.*

    term match {
      case Select(_, name) if name.contains("copy$default$") => true
      case Apply(Select(_, name), _) if name.contains("copy$default$") => true
      case _ => false
    }
  }

  /** Extract value and apply encoder if needed */
  private def extractValueWithEncoder(using Quotes)(
    term: quotes.reflect.Term,
    schema: TableSchemaInfo,
    fieldName: String
  ): Expr[Any] = {
    import quotes.reflect.*

    // Find the field type from schema
    val fieldSymOpt = TypeRepr.of.typeSymbol.caseFields.find(_.name == fieldName)

    term match {
      case Literal(IntConstant(v)) => '{ ${ Expr(v) }: Any }
      case Literal(LongConstant(v)) => '{ ${ Expr(v) }: Any }
      case Literal(DoubleConstant(v)) => '{ ${ Expr(v) }: Any }
      case Literal(FloatConstant(v)) => '{ ${ Expr(v) }: Any }
      case Literal(StringConstant(v)) => '{ ${ Expr(v) }: Any }
      case Literal(BooleanConstant(v)) => '{ ${ Expr(v) }: Any }

      // Handle lift(value)
      case Apply(TypeApply(Select(_, "lift"), _), List(value)) =>
        value.asExpr

      case Apply(Apply(TypeApply(Select(_, "lift"), _), List(value)), _) =>
        value.asExpr

      // For other expressions, find encoder and use it
      case _ =>
        val tpe = term.tpe.widen
        tpe.asType match {
          case '[t] =>
            Expr.summon[Encoder[t]] match {
              case Some(encoder) => '{ $encoder.encode(${ term.asExprOf[t] }) }
              case None => term.asExpr  // Fall back to using the value directly
            }
        }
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
        val deleteStep = dsl.deleteFrom(tbl)
        // Apply WHERE condition if present
        q.getWhereCondition match {
          case Some(condBuilder) => deleteStep.where(condBuilder(dsl)).asInstanceOf[JooqBaseQuery]
          case None => deleteStep.asInstanceOf[JooqBaseQuery]
        }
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
        // Use the insertReturningBuilder from the insert action
        a.getInsertReturningBuilder match {
          case Some(builder) =>
            builder(dsl)
              .returningResult(DSL.field(DSL.name(${ Expr(fieldName) })))
              .asInstanceOf[ResultQuery[Record]]
          case None =>
            throw new IllegalStateException("returningGenerated can only be used with insert actions")
        }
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
