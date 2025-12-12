package sorm.schema

import scala.quoted.*
import sorm.dialect.Dialect
import sorm.ast.DataType
import zio.*
import javax.sql.DataSource
import java.sql.SQLException
import sorm.annotation.*

/** Macro implementations for schema operations */
object SchemaMacro {

  def migrateImpl[T <: Product: Type](dialectExpr: Expr[Dialect])(using Quotes): Expr[ZIO[DataSource, SQLException, MigrationResult]] = {
    import quotes.reflect.*

    val tableDef = buildTableDefExpr[T](dialectExpr)

    '{
      val dialect = $dialectExpr
      val expected = $tableDef
      SchemaOps.executeMigration(dialect, expected)
    }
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

    // 获取 case class 的伴生对象中的默认值方法
    val companionMethods = sym.companionModule.methodMembers
    val defaultMethods = companionMethods.filter(_.name.startsWith("$lessinit$greater$default$"))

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

      // 提取默认值并直接渲染为字符串（运行时通过 dialect）
      val defaultValueExpr = extractDefaultValue(sym, idx, innerType, dialectExpr)

      '{
        ColumnDef(
          ${ Expr(colName) },
          $dataTypeExpr,
          ${ Expr(isOption) },
          ${ Expr(isAutoInc) },
          $defaultValueExpr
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

  /** 提取默认值并直接渲染为字符串
    *
    * 识别的模式：
    * - 字面量: "text", 123, true
    * - Instant.now() -> CurrentTimestamp
    * - UUID.randomUUID() -> RandomUuid
    * - 其他复杂表达式 -> None
    */
  private def extractDefaultValue(using Quotes)(
    classSym: quotes.reflect.Symbol,
    paramIdx: Int,
    paramType: quotes.reflect.TypeRepr,
    dialectExpr: Expr[Dialect]
  ): Expr[Option[String]] = {
    import quotes.reflect.*

    // 查找默认值方法
    val defaultMethodName = s"$$lessinit$$greater$$default$$${paramIdx + 1}"
    val companionModule = classSym.companionModule

    val defaultMethod = companionModule.methodMember(defaultMethodName).headOption

    defaultMethod match {
      case None => '{ None }
      case Some(method) =>
        // 获取默认值的 AST
        val methodTree = method.tree
        methodTree match {
          case DefDef(_, _, _, Some(rhs)) =>
            analyzeDefaultExpr(rhs, paramType, dialectExpr)
          case _ =>
            '{ None }
        }
    }
  }

  /** 分析默认值表达式，直接渲染为 SQL 字符串 */
  private def analyzeDefaultExpr(using Quotes)(
    expr: quotes.reflect.Term,
    paramType: quotes.reflect.TypeRepr,
    dialectExpr: Expr[Dialect]
  ): Expr[Option[String]] = {
    import quotes.reflect.*

    expr match {
      // 字符串字面量 -> 使用 dialect.renderStringDefault
      case Literal(StringConstant(s)) =>
        '{ Some($dialectExpr.renderStringDefault(${ Expr(s) })) }

      // 数值字面量 -> 直接 toString
      case Literal(IntConstant(i)) =>
        '{ Some(${ Expr(i.toString) }) }

      case Literal(LongConstant(l)) =>
        '{ Some(${ Expr(l.toString) }) }

      case Literal(DoubleConstant(d)) =>
        '{ Some(${ Expr(d.toString) }) }

      case Literal(FloatConstant(f)) =>
        '{ Some(${ Expr(f.toDouble.toString) }) }

      // 布尔字面量 -> 使用 dialect.renderBooleanDefault
      case Literal(BooleanConstant(b)) =>
        '{ Some($dialectExpr.renderBooleanDefault(${ Expr(b) })) }

      // Instant.now() 或 OffsetDateTime.now() 或 ZonedDateTime.now() 或 LocalDateTime.now()
      case Apply(Select(qualifier, "now"), Nil) =>
        val qualType = qualifier.tpe.widen
        if qualType.typeSymbol.fullName.contains("Instant") ||
           qualType.typeSymbol.fullName.contains("OffsetDateTime") ||
           qualType.typeSymbol.fullName.contains("ZonedDateTime") ||
           qualType.typeSymbol.fullName.contains("LocalDateTime") then
          '{ Some($dialectExpr.currentTimestampDefault) }
        else
          '{ None }

      // Instant.now 无括号版本
      case Select(qualifier, "now") =>
        val qualType = qualifier.tpe.widen
        if qualType.typeSymbol.fullName.contains("Instant") ||
           qualType.typeSymbol.fullName.contains("OffsetDateTime") ||
           qualType.typeSymbol.fullName.contains("ZonedDateTime") ||
           qualType.typeSymbol.fullName.contains("LocalDateTime") then
          '{ Some($dialectExpr.currentTimestampDefault) }
        else
          '{ None }

      // UUID.randomUUID()
      case Apply(Select(qualifier, "randomUUID"), Nil) =>
        val qualType = qualifier.tpe.widen
        if qualType.typeSymbol.fullName.contains("UUID") then
          '{ Some($dialectExpr.randomUuidDefault) }
        else
          '{ None }

      // 其他复杂表达式
      case _ =>
        '{ None }
    }
  }

  private def toSnakeCase(name: String): String =
    name.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase
}
