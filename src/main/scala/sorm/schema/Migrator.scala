package sorm.schema

import scala.quoted.*
import sorm.dialect.Dialect
import sorm.ast.DataType
import sorm.query.Query
import java.sql.SQLException
import sorm.annotation.*

/** Macro implementations for schema operations */
object SchemaMacro {

  def migrateImpl[T <: Product: Type](queryExpr: Expr[Query[?]])(using Quotes): Expr[Either[SQLException, MigrationResult]] = {
    import quotes.reflect.*

    val dialectExpr = '{ $queryExpr.dialect }
    val tableDef = buildTableDefExpr[T](dialectExpr)

    '{
      val query = $queryExpr
      val expected = $tableDef
      executeMigration(query, expected)
    }
  }

  /** Execute migration with a given expected schema */
  private def executeMigration(query: Query[?], expected: TableDef): Either[SQLException, MigrationResult] = {
    for {
      actual <- query.readTableSchema(expected.name)
      diffs = SchemaDiff.compare(expected, actual)
      ddls = diffs.map(diff => query.dialect.render(diff.toStatement).sql)
      result <- if ddls.isEmpty then
        Right(MigrationResult(expected.name, diffs, ddls, true))
      else
        query.executeDDL(ddls).map(_ => MigrationResult(expected.name, diffs, ddls, true))
          .left.map(e => MigrationResult(expected.name, diffs, ddls, false, Some(e.getMessage)))
          .fold(r => Right(r), r => Right(r))
    } yield result
  }

  def previewImpl[T <: Product: Type](dialectExpr: Expr[Dialect])(using Quotes): Expr[List[String]] = {
    import quotes.reflect.*

    val tableDefExpr = buildTableDefExpr[T](dialectExpr)

    '{
      val dialect = $dialectExpr
      val expected = $tableDefExpr
      List(SchemaDiff.CreateTable(expected).toSql(dialect))
    }
  }

  def createTableDDLImpl[T <: Product: Type](dialectExpr: Expr[Dialect])(using Quotes): Expr[String] = {
    import quotes.reflect.*

    val tableDefExpr = buildTableDefExpr[T](dialectExpr)

    '{
      val dialect = $dialectExpr
      val tblDef = $tableDefExpr
      SchemaDiff.CreateTable(tblDef).toSql(dialect)
    }
  }

  private def buildTableDefExpr[T <: Product: Type](dialectExpr: Expr[Dialect])(using Quotes): Expr[TableDef] = {
    import quotes.reflect.*

    val sym = TypeRepr.of[T].typeSymbol

    if !sym.flags.is(Flags.Case) then
      report.errorAndAbort(s"${sym.name} must be a case class")

    val tableName = extractTableName(sym)
    val columnDefs = extractColumnDefs[T](sym, dialectExpr)
    val primaryKey = extractPrimaryKey[T](sym)
    val indexes = extractIndexes[T](sym)

    '{
      TableDef(
        ${ Expr(tableName) },
        ${ Expr.ofList(columnDefs) },
        ${ primaryKey },
        ${ Expr.ofList(indexes) }
      )
    }
  }

  private def extractTableName(using Quotes)(sym: quotes.reflect.Symbol): String = {
    import quotes.reflect.*

    sym.annotations.collectFirst {
      case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
        if tpt.tpe =:= TypeRepr.of[table] => name
    }.getOrElse(toSnakeCase(sym.name))
  }

  private def extractColumnDefs[T: Type](using Quotes)(
    sym: quotes.reflect.Symbol,
    dialectExpr: Expr[Dialect]
  ): List[Expr[ColumnDef]] = {
    import quotes.reflect.*

    val constructorParams = sym.primaryConstructor.paramSymss.flatten
    val caseFields = sym.caseFields

    constructorParams.zipWithIndex.map { case (param, idx) =>
      val colName = param.annotations.collectFirst {
        case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
          if tpt.tpe =:= TypeRepr.of[column] => name
      }.getOrElse(toSnakeCase(param.name))

      val isAutoInc = param.annotations.exists { ann =>
        ann.tpe =:= TypeRepr.of[autoIncrement] ||
        (ann match {
          case Apply(Select(New(tpt), _), _) => tpt.tpe =:= TypeRepr.of[autoIncrement]
          case _ => false
        })
      }

      // Get field type
      val fieldType = if idx < caseFields.length then
        caseFields(idx).tree match {
          case vd: ValDef => vd.tpt.tpe
          case _ => TypeRepr.of[Any]
        }
      else TypeRepr.of[Any]

      val (isOption, innerType) = fieldType match {
        case AppliedType(outer, List(inner)) if outer.typeSymbol == TypeRepr.of[Option[?]].typeSymbol =>
          (true, inner)
        case other =>
          (false, other)
      }

      // 提取注解
      val annotations = param.annotations

      // 根据注解和类型确定 DataType
      val dataTypeExpr = scalaTypeToDataType(innerType, annotations)

      '{
        ColumnDef(
          ${ Expr(colName) },
          $dataTypeExpr,
          ${ Expr(isOption) },
          ${ Expr(isAutoInc) }
        )
      }
    }
  }

  private def extractPrimaryKey[T: Type](using Quotes)(sym: quotes.reflect.Symbol): Expr[Option[List[String]]] = {
    import quotes.reflect.*

    val constructorParams = sym.primaryConstructor.paramSymss.flatten

    val pkColumns = constructorParams.filter { param =>
      param.annotations.exists { ann =>
        ann.tpe =:= TypeRepr.of[pk] ||
        (ann match {
          case Apply(Select(New(tpt), _), _) => tpt.tpe =:= TypeRepr.of[pk]
          case _ => false
        })
      }
    }.map { param =>
      param.annotations.collectFirst {
        case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
          if tpt.tpe =:= TypeRepr.of[column] => name
      }.getOrElse(toSnakeCase(param.name))
    }

    if pkColumns.isEmpty then '{ None }
    else '{ Some(${ Expr(pkColumns) }) }
  }

  private def extractIndexes[T: Type](using Quotes)(sym: quotes.reflect.Symbol): List[Expr[IndexDef]] = {
    import quotes.reflect.*

    val constructorParams = sym.primaryConstructor.paramSymss.flatten

    constructorParams.flatMap { param =>
      param.annotations.collect {
        case Apply(Select(New(tpt), _), args) if tpt.tpe =:= TypeRepr.of[index] =>
          val indexName = args.collectFirst {
            case Literal(StringConstant(name)) => name
          }.getOrElse("")

          val isUnique = args.collectFirst {
            case NamedArg("unique", Literal(BooleanConstant(v))) => v
          }.getOrElse(false)

          val colName = param.annotations.collectFirst {
            case Apply(Select(New(tpt2), _), List(Literal(StringConstant(name))))
              if tpt2.tpe =:= TypeRepr.of[column] => name
          }.getOrElse(toSnakeCase(param.name))

          val actualIndexName = if indexName.isEmpty then s"idx_${colName}" else indexName

          '{ IndexDef(${ Expr(actualIndexName) }, List(${ Expr(colName) }), ${ Expr(isUnique) }) }
      }
    }
  }

  /** 根据 Scala 类型和注解确定 DataType
    *
    * 优先级：
    * 1. 注解优先: @varchar(100), @text, @decimal(10,2)
    * 2. 默认映射: Int -> Integer, Long -> BigInt, etc.
    */
  private def scalaTypeToDataType(using Quotes)(
    tpe: quotes.reflect.TypeRepr,
    annotations: List[quotes.reflect.Term]
  ): Expr[sorm.ast.DataType] = {
    import quotes.reflect.*

    // 1. 检查注解
    val annotatedType = extractDataTypeFromAnnotations(annotations)
    if annotatedType.isDefined then return annotatedType.get

    // 2. 默认类型映射
    if tpe =:= TypeRepr.of[Int] then '{ DataType.Integer }
    else if tpe =:= TypeRepr.of[Long] then '{ DataType.BigInt }
    else if tpe =:= TypeRepr.of[Short] then '{ DataType.Integer }  // 简化：Short -> Integer
    else if tpe =:= TypeRepr.of[Byte] then '{ DataType.Integer }   // 简化：Byte -> Integer
    else if tpe =:= TypeRepr.of[Float] then '{ DataType.Double }   // 简化：Float -> Double
    else if tpe =:= TypeRepr.of[Double] then '{ DataType.Double }
    else if tpe =:= TypeRepr.of[Boolean] then '{ DataType.Boolean }
    else if tpe =:= TypeRepr.of[String] then '{ DataType.Varchar(DataType.DefaultVarcharLength) }
    else if tpe =:= TypeRepr.of[BigDecimal] then '{ DataType.Decimal(DataType.DefaultDecimalPrecision, DataType.DefaultDecimalScale) }
    else if tpe =:= TypeRepr.of[java.math.BigDecimal] then '{ DataType.Decimal(DataType.DefaultDecimalPrecision, DataType.DefaultDecimalScale) }
    else if tpe =:= TypeRepr.of[BigInt] then '{ DataType.Decimal(38, 0) }
    else if tpe =:= TypeRepr.of[java.math.BigInteger] then '{ DataType.Decimal(38, 0) }
    // 时间类型：只支持带时区的类型，统一映射到 Timestamptz
    else if tpe =:= TypeRepr.of[java.time.Instant] then '{ DataType.Timestamptz }
    else if tpe =:= TypeRepr.of[java.time.OffsetDateTime] then '{ DataType.Timestamptz }
    else if tpe =:= TypeRepr.of[java.time.ZonedDateTime] then '{ DataType.Timestamptz }
    // 不支持无时区类型：LocalDate, LocalTime, LocalDateTime
    else if tpe =:= TypeRepr.of[java.time.LocalDate] then
      report.errorAndAbort("LocalDate is not supported. Use Instant, OffsetDateTime, or ZonedDateTime instead.")
    else if tpe =:= TypeRepr.of[java.time.LocalTime] then
      report.errorAndAbort("LocalTime is not supported. Use Instant, OffsetDateTime, or ZonedDateTime instead.")
    else if tpe =:= TypeRepr.of[java.time.LocalDateTime] then
      report.errorAndAbort("LocalDateTime is not supported (timezone ambiguity). Use Instant, OffsetDateTime, or ZonedDateTime instead.")
    else if tpe =:= TypeRepr.of[java.util.UUID] then '{ DataType.Uuid }
    else if tpe =:= TypeRepr.of[Array[Byte]] then '{ DataType.Bytea }
    else '{ DataType.Text }  // 未知类型默认为 Text
  }

  /** 从注解提取 DataType */
  private def extractDataTypeFromAnnotations(using Quotes)(
    annotations: List[quotes.reflect.Term]
  ): Option[Expr[DataType]] = {
    import quotes.reflect.*

    annotations.collectFirst {
      // @varchar(100)
      case Apply(Select(New(tpt), _), List(Literal(IntConstant(length))))
        if tpt.tpe =:= TypeRepr.of[varchar] =>
          '{ DataType.Varchar(${ Expr(length) }) }

      // @text
      case ann if ann.tpe =:= TypeRepr.of[text] =>
        '{ DataType.Text }

      // @decimal(20, 8)
      case Apply(Select(New(tpt), _), List(Literal(IntConstant(p)), Literal(IntConstant(s))))
        if tpt.tpe =:= TypeRepr.of[decimal] =>
          '{ DataType.Decimal(${ Expr(p) }, ${ Expr(s) }) }
    }
  }

  private def toSnakeCase(name: String): String =
    name.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase
}
