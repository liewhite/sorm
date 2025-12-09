package sorm.dialect

/** SQL 渲染结果
  *
  * @param sql    带占位符的 SQL 语句
  * @param params 参数列表，按顺序对应占位符
  */
case class RenderedSQL(
  sql: String,
  params: List[Any]
) {

  /** 内联参数的 SQL (用于调试和日志)
    *
    * 注意：此方法仅用于调试，不应用于实际执行
    */
  def inlinedSQL: String = {
    var result = sql
    params.foreach { p =>
      val replacement = p match {
        case s: String         => s"'${s.replace("'", "''")}'"
        case null              => "NULL"
        case b: Boolean        => if b then "TRUE" else "FALSE"
        case bd: BigDecimal    => bd.toString
        case d: java.time.LocalDate => s"'$d'"
        case dt: java.time.LocalDateTime => s"'$dt'"
        case t: java.time.LocalTime => s"'$t'"
        case u: java.util.UUID => s"'$u'"
        case arr: Array[Byte]  => s"X'${arr.map("%02x".format(_)).mkString}'"
        case other             => other.toString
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
  def withParam(param: Any): RenderedSQL =
    copy(params = params :+ param)
}

object RenderedSQL {
  /** 空渲染结果 */
  val empty: RenderedSQL = RenderedSQL("", Nil)

  /** 仅 SQL 无参数 */
  def sql(s: String): RenderedSQL = RenderedSQL(s, Nil)

  /** 带单个参数 */
  def withParam(s: String, param: Any): RenderedSQL = RenderedSQL(s, List(param))
}
