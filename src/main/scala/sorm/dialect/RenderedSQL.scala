package sorm.dialect

import sorm.ast.SqlParam
import sorm.ast.SqlParam.*

/** SQL 渲染结果
  *
  * @param sql    带占位符的 SQL 语句
  * @param params 参数列表，按顺序对应占位符 (类型安全)
  */
case class RenderedSQL(
  sql: String,
  params: List[SqlParam]
) {

  /** 内联参数的 SQL (用于调试和日志)
    *
    * 注意：此方法仅用于调试，不应用于实际执行
    */
  def inlinedSQL: String = {
    var result = sql
    params.foreach { p =>
      val replacement = p match {
        case StringP(s)         => s"'${s.replace("'", "''")}'"
        case NullP              => "NULL"
        case BooleanP(b)        => if b then "TRUE" else "FALSE"
        case IntP(i)            => i.toString
        case LongP(l)           => l.toString
        case ShortP(s)          => s.toString
        case ByteP(b)           => b.toString
        case FloatP(f)          => f.toString
        case DoubleP(d)         => d.toString
        case BigDecimalP(bd)    => bd.toString
        case LocalDateP(d)      => s"'$d'"
        case LocalTimeP(t)      => s"'$t'"
        case LocalDateTimeP(dt) => s"'$dt'"
        case TimestampP(ts)     => s"'$ts'"
        case OffsetDateTimeP(odt) => s"'$odt'"
        case BytesP(arr)        => s"X'${arr.map("%02x".format(_)).mkString}'"
      }
      result = result.replaceFirst("\\?", java.util.regex.Matcher.quoteReplacement(replacement))
    }
    result
  }

  /** 合并两个渲染结果 */
  def ++(other: RenderedSQL): RenderedSQL =
    RenderedSQL(sql + other.sql, params ++ other.params)

  /** 添加 SQL 片段 */
  def append(sqlFragment: String): RenderedSQL =
    copy(sql = sql + sqlFragment)

  /** 添加参数 */
  def withParam(param: SqlParam): RenderedSQL =
    copy(params = params :+ param)
}

object RenderedSQL {
  /** 空渲染结果 */
  val empty: RenderedSQL = RenderedSQL("", Nil)

  /** 仅 SQL 无参数 */
  def sql(s: String): RenderedSQL = RenderedSQL(s, Nil)

  /** 带单个参数 */
  def withParam(s: String, param: SqlParam): RenderedSQL = RenderedSQL(s, List(param))
}
