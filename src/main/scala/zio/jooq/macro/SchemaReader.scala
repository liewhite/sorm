package zio.jooq.`macro`

import scala.quoted.*
import zio.jooq.annotation.*

/** Column metadata information */
case class ColumnInfo(
  scalaName: String,
  dbName: String,
  isPrimaryKey: Boolean,
  isAutoIncrement: Boolean,
  isOption: Boolean
)

/** Table schema information - full version with all metadata */
case class FullTableSchema(
  tableName: String,
  columns: List[ColumnInfo]
) {
  def columnNames: List[String] = columns.map(_.dbName)
  def scalaFieldNames: List[String] = columns.map(_.scalaName)
}

object SchemaReader {

  /** Read schema information at compile time */
  inline def readSchema[T]: FullTableSchema = ${ readSchemaImpl[T] }

  /** Get table name at compile time */
  inline def tableName[T]: String = ${ tableNameImpl[T] }

  /** Get column names at compile time */
  inline def columnNames[T]: List[String] = ${ columnNamesImpl[T] }

  private def readSchemaImpl[T: Type](using Quotes): Expr[FullTableSchema] = {
    import quotes.reflect.*

    val sym = TypeRepr.of[T].typeSymbol

    // Verify it's a case class
    if !sym.flags.is(Flags.Case) then
      report.errorAndAbort(s"${sym.name} must be a case class")

    val tableName = extractTableName(sym)
    val columns = extractColumns[T](sym)

    '{
      FullTableSchema(
        ${ Expr(tableName) },
        ${
          val columnExprs = columns.map { info =>
            '{
              ColumnInfo(
                ${ Expr(info.scalaName) },
                ${ Expr(info.dbName) },
                ${ Expr(info.isPrimaryKey) },
                ${ Expr(info.isAutoIncrement) },
                ${ Expr(info.isOption) }
              )
            }
          }
          Expr.ofList(columnExprs)
        }
      )
    }
  }

  private def tableNameImpl[T: Type](using Quotes): Expr[String] = {
    import quotes.reflect.*
    val sym = TypeRepr.of[T].typeSymbol
    Expr(extractTableName(sym))
  }

  private def columnNamesImpl[T: Type](using Quotes): Expr[List[String]] = {
    import quotes.reflect.*
    val sym = TypeRepr.of[T].typeSymbol
    val columns = extractColumns[T](sym)
    Expr(columns.map(_.dbName))
  }

  private def extractTableName(using Quotes)(sym: quotes.reflect.Symbol): String = {
    import quotes.reflect.*

    sym.annotations.collectFirst {
      case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
        if tpt.tpe =:= TypeRepr.of[table] => name
    }.getOrElse(toSnakeCase(sym.name))
  }

  private def extractColumns[T: Type](using Quotes)(sym: quotes.reflect.Symbol): List[ColumnInfo] = {
    import quotes.reflect.*

    // In Scala 3, annotations on case class parameters are on the constructor params, not case fields
    val constructorParams = sym.primaryConstructor.paramSymss.flatten
    val caseFieldsSeq = sym.caseFields

    constructorParams.zipWithIndex.map { case (param, idx) =>
      val colName = param.annotations.collectFirst {
        case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
          if tpt.tpe =:= TypeRepr.of[column] => name
      }.getOrElse(toSnakeCase(param.name))

      val isPk = param.annotations.exists { ann =>
        ann.tpe =:= TypeRepr.of[pk] ||
        (ann match {
          case Apply(Select(New(tpt), _), _) => tpt.tpe =:= TypeRepr.of[pk]
          case _ => false
        })
      }

      val isAutoInc = param.annotations.exists { ann =>
        ann.tpe =:= TypeRepr.of[autoIncrement] ||
        (ann match {
          case Apply(Select(New(tpt), _), _) => tpt.tpe =:= TypeRepr.of[autoIncrement]
          case _ => false
        })
      }

      // Get field type from corresponding case field
      val fieldType = if idx < caseFieldsSeq.length then
        caseFieldsSeq(idx).tree match {
          case vd: ValDef => vd.tpt.tpe
          case _ => TypeRepr.of[Any]
        }
      else TypeRepr.of[Any]

      val isOption = fieldType.typeSymbol == TypeRepr.of[Option[?]].typeSymbol

      ColumnInfo(param.name, colName, isPk, isAutoInc, isOption)
    }
  }

  /** Convert camelCase to snake_case */
  private def toSnakeCase(name: String): String = {
    name.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase
  }
}
