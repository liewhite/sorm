package sorm.`macro`

import scala.quoted.*
import sorm.annotation.{table, column, autoIncrement}

/** 宏公共工具方法
  *
  * 提取重复的宏辅助逻辑，减少代码重复。
  */
object MacroHelpers {

  // ========== Schema 相关 ==========

  case class TableSchemaInfo(tableName: String, columns: List[ColumnSchemaInfo]) {
    def columnNames: List[String] = columns.map(_.dbName)
  }

  case class ColumnSchemaInfo(scalaName: String, dbName: String, isAutoIncrement: Boolean = false)

  /** 从 case class 读取 schema 信息 */
  def readSchema[T: Type](using Quotes): TableSchemaInfo = {
    import quotes.reflect.*

    val sym = TypeRepr.of[T].typeSymbol

    if !sym.flags.is(Flags.Case) then
      report.errorAndAbort(s"${sym.name} must be a case class")

    val tableName = sym.annotations.collectFirst {
      case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
        if tpt.tpe =:= TypeRepr.of[table] => name
    }.getOrElse(toSnakeCase(sym.name))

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

  def toSnakeCase(name: String): String =
    name.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase

  // ========== Lambda 解析工具 ==========

  /** 解包 Inlined 节点 */
  def unwrap(using Quotes)(term: quotes.reflect.Term): quotes.reflect.Term = {
    import quotes.reflect.*
    term match {
      case Inlined(_, _, inner) => unwrap(inner)
      case other => other
    }
  }

  /** 从 Term 提取 lambda 参数名和 body */
  def extractLambda(using Quotes)(term: quotes.reflect.Term): Option[(String, quotes.reflect.Term)] = {
    import quotes.reflect.*
    term match {
      case Block(List(DefDef(_, List(List(valDef: ValDef)), _, Some(body))), _) =>
        Some((valDef.name, body))
      case Block(_, Lambda(List(valDef: ValDef), body)) =>
        Some((valDef.name, body.asInstanceOf[Term]))
      case Lambda(List(valDef: ValDef), body) =>
        Some((valDef.name, body.asInstanceOf[Term]))
      case _ => None
    }
  }

  /** 从 lambda 表达式提取字段名 (_.fieldName) */
  def extractFieldName[T: Type, R: Type](using Quotes)(
    expr: Expr[T => R],
    schema: TableSchemaInfo
  ): String = {
    import quotes.reflect.*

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

  /** 提取字段名（不需要 schema，用于 MappedQuery 等） */
  def extractFieldNameSimple[R: Type, S: Type](using Quotes)(expr: Expr[R => S]): String = {
    import quotes.reflect.*

    val unwrapped = unwrap(expr.asTerm)
    extractLambda(unwrapped) match {
      case Some((paramName, body)) =>
        body match {
          case Select(Ident(name), fieldName) if name == paramName =>
            toSnakeCase(fieldName)
          case Ident(name) if name == paramName =>
            toSnakeCase(Type.show[S].split('.').last)
          case Select(Ident(name), accessor) if name == paramName && accessor.startsWith("_") =>
            accessor
          case _ =>
            report.errorAndAbort(s"Cannot extract field name: ${body.show}")
        }
      case None =>
        report.errorAndAbort(s"Cannot parse expression: ${expr.asTerm.show}")
    }
  }
}
