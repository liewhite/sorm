package zio.jooq.`macro`

import scala.quoted.*
import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect, Field, Condition, SelectConditionStep, SelectWhereStep}
import org.jooq.impl.DSL
import zio.jooq.dsl.Query
import zio.jooq.wrapper.{JooqQuery, JooqAction, JooqActionReturning}
import zio.jooq.codec.{Decoder, Encoder}
import zio.jooq.annotation.{table, column}
import zio.jooq.dsl.SortNulls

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

  /** Implement sortBy with direction and nulls handling */
  def sortByImpl[T: Type, R: Type](
    queryExpr: Expr[JooqQuery[T]],
    orderExpr: Expr[T => R],
    descExpr: Expr[Boolean],
    nullsExpr: Expr[SortNulls]
  )(using Quotes): Expr[JooqQuery[T]] = {
    import quotes.reflect.*

    val fieldName = extractFieldName[T, R](orderExpr)

    '{
      val q = $queryExpr
      val originalBuilder = q.getQueryBuilder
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
          case _ =>
            baseQuery
        }
      }
      new JooqQuery[T](newBuilder, q.getDecoder, q.getDialect)
    }
  }

  /** Implement sortBy with multiple fields (internal - simplified) */
  def sortByMultiImpl[T: Type](
    queryExpr: Expr[JooqQuery[T]],
    fieldsExpr: Expr[List[(T => Any, Boolean, SortNulls)]]
  )(using Quotes): Expr[JooqQuery[T]] = {
    // This is a simplified version - for full multi-field support we'd need more complex parsing
    // For now, just return the query unchanged (will be implemented properly later if needed)
    queryExpr
  }

  /** Implement sortBy with two fields and directions */
  def sortByMulti2Impl[T: Type, R1: Type, R2: Type](
    queryExpr: Expr[JooqQuery[T]],
    f1Expr: Expr[(T => R1, Boolean)],
    f2Expr: Expr[(T => R2, Boolean)]
  )(using Quotes): Expr[JooqQuery[T]] = {
    import quotes.reflect.*

    // Extract field names from the tuple expressions
    val (fieldName1, desc1) = extractFieldAndDirection[T, R1](f1Expr)
    val (fieldName2, desc2) = extractFieldAndDirection[T, R2](f2Expr)

    '{
      val q = $queryExpr
      val originalBuilder = q.getQueryBuilder

      val newBuilder = (dsl: DSLContext) => {
        val baseQuery = originalBuilder(dsl)
        baseQuery match {
          case selectQuery: org.jooq.SelectOrderByStep[?] =>
            val field1 = DSL.field(DSL.name(${ Expr(fieldName1) }))
            val field2 = DSL.field(DSL.name(${ Expr(fieldName2) }))
            val sort1 = if (${ Expr(desc1) }) field1.desc() else field1.asc()
            val sort2 = if (${ Expr(desc2) }) field2.desc() else field2.asc()
            selectQuery.orderBy(sort1, sort2).asInstanceOf[ResultQuery[Record]]
          case _ =>
            baseQuery
        }
      }
      new JooqQuery[T](newBuilder, q.getDecoder, q.getDialect)
    }
  }

  private def extractFieldAndDirection[T: Type, R: Type](expr: Expr[(T => R, Boolean)])(using Quotes): (String, Boolean) = {
    import quotes.reflect.*

    val schema = readSchema[T]

    def unwrap(term: Term): Term = term match {
      case Inlined(_, _, inner) => unwrap(inner)
      case other => other
    }

    val unwrapped = unwrap(expr.asTerm)
    unwrapped match {
      // (_.field, true/false)
      case Apply(TypeApply(Select(_, "apply"), _), List(lambda, descLit)) =>
        val fieldName = extractFieldNameFromLambda(unwrap(lambda), schema)
        val desc = descLit match {
          case Literal(BooleanConstant(v)) => v
          case _ => false
        }
        (fieldName, desc)
      case _ =>
        report.errorAndAbort(s"Cannot parse sort field tuple: ${expr.asTerm.show}")
    }
  }

  private def extractFieldNameFromLambda(using Quotes)(term: quotes.reflect.Term, schema: TableSchemaInfo): String = {
    import quotes.reflect.*

    def extractLambda(t: Term): Option[(String, Term)] = t match {
      case Block(List(DefDef(_, List(List(valDef: ValDef)), _, Some(body))), _) =>
        Some((valDef.name, body))
      case Block(_, Lambda(List(valDef: ValDef), body)) =>
        Some((valDef.name, body.asInstanceOf[Term]))
      case Lambda(List(valDef: ValDef), body) =>
        Some((valDef.name, body.asInstanceOf[Term]))
      case _ => None
    }

    extractLambda(term) match {
      case Some((paramName, body)) =>
        body match {
          case Select(Ident(name), fieldName) if name == paramName =>
            schema.columns.find(_.scalaName == fieldName)
              .map(_.dbName)
              .getOrElse(toSnakeCase(fieldName))
          case _ =>
            report.errorAndAbort(s"Cannot extract field name from lambda body: ${body.show}")
        }
      case None =>
        report.errorAndAbort(s"Cannot parse lambda: ${term.show}")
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

  // ========== Aggregate Methods ==========

  /** Implement count - SELECT COUNT(*) FROM table */
  def countImpl[T: Type](queryExpr: Expr[JooqQuery[T]])(using Quotes): Expr[zio.ZIO[javax.sql.DataSource, java.sql.SQLException, Long]] = {
    import quotes.reflect.*

    val schema = readSchema[T]

    '{
      import org.jooq.impl.DSL
      import zio.*
      import javax.sql.DataSource
      import java.sql.SQLException

      val q = $queryExpr
      val dialect = q.getDialect
      ZIO.serviceWithZIO[DataSource] { ds =>
        ZIO.attemptBlocking {
          val conn = ds.getConnection()
          try {
            val dsl = DSL.using(conn, dialect)
            val table = DSL.table(DSL.name(${ Expr(schema.tableName) }))
            val result = dsl.selectCount().from(table).fetchOne()
            result.value1().longValue()
          } finally {
            conn.close()
          }
        }.refineToOrDie[SQLException]
      }
    }
  }

  /** Implement groupBy - returns GroupedQuery */
  def groupByImpl[T: Type, K: Type](
    queryExpr: Expr[JooqQuery[T]],
    keyExpr: Expr[T => K]
  )(using Quotes): Expr[zio.jooq.wrapper.GroupedQuery[T, K]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, K](keyExpr)

    // Get decoder for K
    val keyDecoder = Expr.summon[Decoder[K]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[K]}")
    }

    '{
      import zio.jooq.wrapper.GroupedQuery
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

  /** Implement sum aggregate */
  def sumImpl[T: Type, R: Type](
    queryExpr: Expr[JooqQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[zio.ZIO[javax.sql.DataSource, java.sql.SQLException, BigDecimal]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr)

    '{
      import org.jooq.impl.DSL
      import zio.*
      import javax.sql.DataSource
      import java.sql.SQLException

      val q = $queryExpr
      val dialect = q.getDialect
      ZIO.serviceWithZIO[DataSource] { ds =>
        ZIO.attemptBlocking {
          val conn = ds.getConnection()
          try {
            val dsl = DSL.using(conn, dialect)
            val table = DSL.table(DSL.name(${ Expr(schema.tableName) }))
            // Use raw SQL expression for SUM to avoid type coercion issues
            val sumExpr = DSL.field(s"SUM(${${ Expr(fieldName) }})", classOf[java.math.BigDecimal])
            val result = dsl.select(sumExpr).from(table).fetchOne()
            Option(result.value1()).map(n => BigDecimal(n)).getOrElse(BigDecimal(0))
          } finally {
            conn.close()
          }
        }.refineToOrDie[SQLException]
      }
    }
  }

  /** Implement avg aggregate */
  def avgImpl[T: Type, R: Type](
    queryExpr: Expr[JooqQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[zio.ZIO[javax.sql.DataSource, java.sql.SQLException, BigDecimal]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr)

    '{
      import org.jooq.impl.DSL
      import zio.*
      import javax.sql.DataSource
      import java.sql.SQLException

      val q = $queryExpr
      val dialect = q.getDialect
      ZIO.serviceWithZIO[DataSource] { ds =>
        ZIO.attemptBlocking {
          val conn = ds.getConnection()
          try {
            val dsl = DSL.using(conn, dialect)
            val table = DSL.table(DSL.name(${ Expr(schema.tableName) }))
            // Use raw SQL expression for AVG to avoid type coercion issues
            val avgExpr = DSL.field(s"AVG(${${ Expr(fieldName) }})", classOf[java.math.BigDecimal])
            val result = dsl.select(avgExpr).from(table).fetchOne()
            Option(result.value1()).map(n => BigDecimal(n)).getOrElse(BigDecimal(0))
          } finally {
            conn.close()
          }
        }.refineToOrDie[SQLException]
      }
    }
  }

  /** Implement min aggregate */
  def minImpl[T: Type, R: Type](
    queryExpr: Expr[JooqQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[zio.ZIO[javax.sql.DataSource, java.sql.SQLException, R]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr)

    // Get decoder for R
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }

    '{
      import org.jooq.impl.DSL
      import zio.*
      import javax.sql.DataSource
      import java.sql.SQLException

      val q = $queryExpr
      val dialect = q.getDialect
      ZIO.serviceWithZIO[DataSource] { ds =>
        ZIO.attemptBlocking {
          val conn = ds.getConnection()
          try {
            val dsl = DSL.using(conn, dialect)
            val table = DSL.table(DSL.name(${ Expr(schema.tableName) }))
            val field = DSL.field(DSL.name(${ Expr(fieldName) }))
            val result = dsl.select(DSL.min(field)).from(table).fetchOne()
            $decoder.decode(result, 0)
          } finally {
            conn.close()
          }
        }.refineToOrDie[SQLException]
      }
    }
  }

  /** Implement max aggregate */
  def maxImpl[T: Type, R: Type](
    queryExpr: Expr[JooqQuery[T]],
    fieldExpr: Expr[T => R]
  )(using Quotes): Expr[zio.ZIO[javax.sql.DataSource, java.sql.SQLException, R]] = {
    import quotes.reflect.*

    val schema = readSchema[T]
    val fieldName = extractFieldName[T, R](fieldExpr)

    // Get decoder for R
    val decoder = Expr.summon[Decoder[R]].getOrElse {
      report.errorAndAbort(s"No Decoder found for type ${Type.show[R]}")
    }

    '{
      import org.jooq.impl.DSL
      import zio.*
      import javax.sql.DataSource
      import java.sql.SQLException

      val q = $queryExpr
      val dialect = q.getDialect
      ZIO.serviceWithZIO[DataSource] { ds =>
        ZIO.attemptBlocking {
          val conn = ds.getConnection()
          try {
            val dsl = DSL.using(conn, dialect)
            val table = DSL.table(DSL.name(${ Expr(schema.tableName) }))
            val field = DSL.field(DSL.name(${ Expr(fieldName) }))
            val result = dsl.select(DSL.max(field)).from(table).fetchOne()
            $decoder.decode(result, 0)
          } finally {
            conn.close()
          }
        }.refineToOrDie[SQLException]
      }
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
