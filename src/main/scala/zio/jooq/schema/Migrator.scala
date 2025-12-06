package zio.jooq.schema

import scala.quoted.*
import org.jooq.SQLDialect
import zio.*
import javax.sql.DataSource
import java.sql.SQLException
import zio.jooq.annotation.*

/** Migration result */
case class MigrationResult(
  tableName: String,
  diffs: List[SchemaDiff],
  executedDDLs: List[String],
  success: Boolean,
  error: Option[String] = None
)

/** Macro implementations for schema operations */
object SchemaMacro {
  import zio.jooq.`macro`.SchemaReader

  def migrateImpl[T <: Product: Type](dialectExpr: Expr[SQLDialect])(using Quotes): Expr[ZIO[DataSource, SQLException, MigrationResult]] = {
    import quotes.reflect.*

    val tableDef = buildTableDefExpr[T]

    '{
      val dialect = $dialectExpr
      val expected = $tableDef
      SchemaOps.executeMigration(dialect, expected)
    }
  }

  def previewImpl[T <: Product: Type](dialectExpr: Expr[SQLDialect])(using Quotes): Expr[List[String]] = {
    import quotes.reflect.*

    val tableDefExpr = buildTableDefExpr[T]

    '{
      val dialect = $dialectExpr
      val expected = $tableDefExpr
      List(SchemaDiff.CreateTable(expected).toSql(dialect))
    }
  }

  def createTableDDLImpl[T <: Product: Type](dialectExpr: Expr[SQLDialect])(using Quotes): Expr[String] = {
    import quotes.reflect.*

    val tableDefExpr = buildTableDefExpr[T]

    '{
      val dialect = $dialectExpr
      val tblDef = $tableDefExpr
      SchemaDiff.CreateTable(tblDef).toSql(dialect)
    }
  }

  private def buildTableDefExpr[T <: Product: Type](using Quotes): Expr[TableDef] = {
    import quotes.reflect.*

    val sym = TypeRepr.of[T].typeSymbol

    if !sym.flags.is(Flags.Case) then
      report.errorAndAbort(s"${sym.name} must be a case class")

    val tableName = extractTableName(sym)
    val columnDefs = extractColumnDefs[T](sym)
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

  private def extractColumnDefs[T: Type](using Quotes)(sym: quotes.reflect.Symbol): List[Expr[ColumnDef]] = {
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

      val sqlTypeExpr = scalaTypeToSqlType(innerType)

      '{
        ColumnDef(
          ${ Expr(colName) },
          $sqlTypeExpr,
          ${ Expr(isOption) },
          ${ Expr(isAutoInc) },
          None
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

  private def scalaTypeToSqlType(using Quotes)(tpe: quotes.reflect.TypeRepr): Expr[SqlType] = {
    import quotes.reflect.*

    if tpe =:= TypeRepr.of[Int] then '{ SqlType.Integer }
    else if tpe =:= TypeRepr.of[Long] then '{ SqlType.BigInt }
    else if tpe =:= TypeRepr.of[Short] then '{ SqlType.SmallInt }
    else if tpe =:= TypeRepr.of[Byte] then '{ SqlType.TinyInt }
    else if tpe =:= TypeRepr.of[Float] then '{ SqlType.Float }
    else if tpe =:= TypeRepr.of[Double] then '{ SqlType.Double }
    else if tpe =:= TypeRepr.of[Boolean] then '{ SqlType.Boolean }
    else if tpe =:= TypeRepr.of[String] then '{ SqlType.Varchar(255) }
    else if tpe =:= TypeRepr.of[BigDecimal] then '{ SqlType.Decimal(20, 8) }
    else if tpe =:= TypeRepr.of[java.math.BigDecimal] then '{ SqlType.Decimal(20, 8) }
    else if tpe =:= TypeRepr.of[BigInt] then '{ SqlType.Decimal(38, 0) }
    else if tpe =:= TypeRepr.of[java.math.BigInteger] then '{ SqlType.Decimal(38, 0) }
    else if tpe =:= TypeRepr.of[java.time.LocalDate] then '{ SqlType.Date }
    else if tpe =:= TypeRepr.of[java.time.LocalTime] then '{ SqlType.Time }
    else if tpe =:= TypeRepr.of[java.time.LocalDateTime] then '{ SqlType.Timestamp }
    else if tpe =:= TypeRepr.of[java.time.Instant] then '{ SqlType.TimestampWithTZ }
    else if tpe =:= TypeRepr.of[java.time.OffsetDateTime] then '{ SqlType.TimestampWithTZ }
    else if tpe =:= TypeRepr.of[java.time.ZonedDateTime] then '{ SqlType.TimestampWithTZ }
    else if tpe =:= TypeRepr.of[java.util.UUID] then '{ SqlType.Uuid }
    else if tpe =:= TypeRepr.of[Array[Byte]] then '{ SqlType.Blob }
    else '{ SqlType.Varchar(255) }  // Default fallback
  }

  private def toSnakeCase(name: String): String =
    name.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase
}
