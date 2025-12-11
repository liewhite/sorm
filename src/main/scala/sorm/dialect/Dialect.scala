package sorm.dialect

import sorm.ast.*

/** SQL 方言 sealed trait
  *
  * 定义如何将 AST 渲染为特定数据库的 SQL 语句。
  * 每个数据库实现自己的 Dialect object。
  *
  * Dialect 同时作为：
  * - 运行时对象：提供 SQL 渲染方法
  * - 类型标记：用于编译时类型安全检查（通过 object 的 singleton type）
  *
  * 使用示例：
  * {{{
  * val query = Query(H2Dialect)        // Query[H2Dialect.type]
  * val ctx = DbContext(ds, H2Dialect)  // DbContext[H2Dialect.type]
  * }}}
  */
sealed trait Dialect {

  /** 方言名称 */
  def name: String

  /** 支持的特性集合 */
  def supportedFeatures: Set[Feature]

  /** 检查语句是否可以在此方言执行 */
  def canExecute(stmt: Statement): Either[UnsupportedFeatureError, Unit] = {
    val required = stmt.requiredFeatures
    val missing = required -- supportedFeatures
    if missing.isEmpty then Right(())
    else Left(UnsupportedFeatureError(missing, name))
  }

  /** 渲染语句为 SQL */
  def render(stmt: Statement): RenderedSQL = stmt match {
    case s: SelectStmt        => renderSelect(s)
    case s: InsertStmt        => renderInsert(s)
    case s: UpdateStmt        => renderUpdate(s)
    case s: DeleteStmt        => renderDelete(s)
    case s: CreateTableStmt   => renderCreateTable(s)
    case s: AlterTableStmt    => renderAlterTable(s)
    case s: DropTableStmt     => renderDropTable(s)
    case s: TruncateTableStmt => renderTruncateTable(s)
    case s: CreateIndexStmt   => renderCreateIndex(s)
    case s: DropIndexStmt     => renderDropIndex(s)
  }

  /** 渲染 SELECT 语句 */
  def renderSelect(stmt: SelectStmt): RenderedSQL

  /** 渲染 INSERT 语句 */
  def renderInsert(stmt: InsertStmt): RenderedSQL

  /** 渲染 UPDATE 语句 */
  def renderUpdate(stmt: UpdateStmt): RenderedSQL

  /** 渲染 DELETE 语句 */
  def renderDelete(stmt: DeleteStmt): RenderedSQL

  /** 渲染 CREATE TABLE 语句 */
  def renderCreateTable(stmt: CreateTableStmt): RenderedSQL

  /** 渲染 ALTER TABLE 语句 */
  def renderAlterTable(stmt: AlterTableStmt): RenderedSQL

  /** 渲染 DROP TABLE 语句 */
  def renderDropTable(stmt: DropTableStmt): RenderedSQL

  /** 渲染 TRUNCATE TABLE 语句 */
  def renderTruncateTable(stmt: TruncateTableStmt): RenderedSQL

  /** 渲染 CREATE INDEX 语句 */
  def renderCreateIndex(stmt: CreateIndexStmt): RenderedSQL

  /** 渲染 DROP INDEX 语句 */
  def renderDropIndex(stmt: DropIndexStmt): RenderedSQL

  /** 引用标识符 (表名、列名等) */
  def quoteIdentifier(name: String): String

  /** 参数占位符 */
  def paramPlaceholder(index: Int): String = "?"

  // ========== 表达式渲染辅助方法 ==========

  /** 渲染值表达式 */
  protected def renderExpr(expr: ValueExpr): RenderedSQL = expr match {
    case ColumnRef(name, table) =>
      val col = table.map(t => s"${quoteIdentifier(t)}.").getOrElse("") + quoteIdentifier(name)
      RenderedSQL.sql(col)

    case Literal(value) =>
      RenderedSQL.withParam("?", value)

    case BinaryOp(left, op, right) =>
      val ls = renderExpr(left)
      val rs = renderExpr(right)
      val opStr = renderBinaryOperator(op)
      RenderedSQL(s"(${ls.sql} $opStr ${rs.sql})", ls.params ++ rs.params)

    case UnaryOp(op, inner) =>
      val es = renderExpr(inner)
      op match {
        case UnaryOperator.Not       => RenderedSQL(s"NOT (${es.sql})", es.params)
        case UnaryOperator.IsNull    => RenderedSQL(s"(${es.sql} IS NULL)", es.params)
        case UnaryOperator.IsNotNull => RenderedSQL(s"(${es.sql} IS NOT NULL)", es.params)
        case UnaryOperator.Negative  => RenderedSQL(s"(- ${es.sql})", es.params)
      }

    case Count(None, false) =>
      RenderedSQL.sql("COUNT(*)")
    case Count(None, true) =>
      RenderedSQL.sql("COUNT(DISTINCT *)")
    case Count(Some(e), false) =>
      val es = renderExpr(e)
      RenderedSQL(s"COUNT(${es.sql})", es.params)
    case Count(Some(e), true) =>
      val es = renderExpr(e)
      RenderedSQL(s"COUNT(DISTINCT ${es.sql})", es.params)

    case Sum(e) =>
      val es = renderExpr(e)
      RenderedSQL(s"SUM(${es.sql})", es.params)

    case Avg(e) =>
      val es = renderExpr(e)
      RenderedSQL(s"AVG(${es.sql})", es.params)

    case Min(e) =>
      val es = renderExpr(e)
      RenderedSQL(s"MIN(${es.sql})", es.params)

    case Max(e) =>
      val es = renderExpr(e)
      RenderedSQL(s"MAX(${es.sql})", es.params)

    case FunctionCall(name, args) =>
      val renderedArgs = args.map(renderExpr)
      val argsStr = renderedArgs.map(_.sql).mkString(", ")
      val params = renderedArgs.flatMap(_.params)
      RenderedSQL(s"$name($argsStr)", params)

    case InExpr(e, values) =>
      val es = renderExpr(e)
      val vs = values.map(renderExpr)
      val valuesStr = vs.map(_.sql).mkString(", ")
      val params = es.params ++ vs.flatMap(_.params)
      RenderedSQL(s"(${es.sql} IN ($valuesStr))", params)

    case BetweenExpr(e, low, high) =>
      val es = renderExpr(e)
      val ls = renderExpr(low)
      val hs = renderExpr(high)
      RenderedSQL(s"(${es.sql} BETWEEN ${ls.sql} AND ${hs.sql})",
        es.params ++ ls.params ++ hs.params)

    case CaseExpr(whenClauses, elseClause) =>
      val whens = whenClauses.map { case (cond, result) =>
        val cs = renderExpr(cond)
        val rs = renderExpr(result)
        (s"WHEN ${cs.sql} THEN ${rs.sql}", cs.params ++ rs.params)
      }
      val elseStr = elseClause.map { e =>
        val es = renderExpr(e)
        (s" ELSE ${es.sql}", es.params)
      }
      val sql = s"CASE ${whens.map(_._1).mkString(" ")}${elseStr.map(_._1).getOrElse("")} END"
      val params = whens.flatMap(_._2) ++ elseStr.toList.flatMap(_._2)
      RenderedSQL(sql, params)

    case SubqueryExpr(query) =>
      val qs = renderSelect(query)
      RenderedSQL(s"(${qs.sql})", qs.params)
  }

  /** 渲染二元运算符 */
  protected def renderBinaryOperator(op: BinaryOperator): String = op match {
    case BinaryOperator.Eq     => "="
    case BinaryOperator.Ne     => "<>"
    case BinaryOperator.Lt     => "<"
    case BinaryOperator.Le     => "<="
    case BinaryOperator.Gt     => ">"
    case BinaryOperator.Ge     => ">="
    case BinaryOperator.And    => "AND"
    case BinaryOperator.Or     => "OR"
    case BinaryOperator.Add    => "+"
    case BinaryOperator.Sub    => "-"
    case BinaryOperator.Mul    => "*"
    case BinaryOperator.Div    => "/"
    case BinaryOperator.Mod    => "%"
    case BinaryOperator.Like   => "LIKE"
    case BinaryOperator.ILike  => "ILIKE"
    case BinaryOperator.Concat => "||"
  }

  /** 渲染 SELECT 列 */
  protected def renderSelectColumn(col: SelectColumn): RenderedSQL = col match {
    case AllColumns(None) =>
      RenderedSQL.sql("*")
    case AllColumns(Some(table)) =>
      RenderedSQL.sql(s"${quoteIdentifier(table)}.*")
    case ExprColumn(expr, None) =>
      renderExpr(expr)
    case ExprColumn(expr, Some(alias)) =>
      val es = renderExpr(expr)
      RenderedSQL(s"${es.sql} AS ${quoteIdentifier(alias)}", es.params)
  }

  /** 渲染 FROM 子句 */
  protected def renderFrom(from: FromClause): RenderedSQL = from match {
    case TableRef(name, None) =>
      RenderedSQL.sql(quoteIdentifier(name))
    case TableRef(name, Some(alias)) =>
      RenderedSQL.sql(s"${quoteIdentifier(name)} ${quoteIdentifier(alias)}")
    case JoinClause(left, right, joinType, on) =>
      val ls = renderFrom(left)
      val rs = renderFrom(right)
      val os = renderExpr(on)
      val joinStr = joinType match {
        case JoinType.Inner => "INNER JOIN"
        case JoinType.Left  => "LEFT JOIN"
        case JoinType.Right => "RIGHT JOIN"
        case JoinType.Full  => "FULL JOIN"
        case JoinType.Cross => "CROSS JOIN"
      }
      RenderedSQL(s"${ls.sql} $joinStr ${rs.sql} ON ${os.sql}",
        ls.params ++ rs.params ++ os.params)
    case SubqueryFrom(query, alias) =>
      val qs = renderSelect(query)
      RenderedSQL(s"(${qs.sql}) ${quoteIdentifier(alias)}", qs.params)
  }

  /** 渲染 ORDER BY 子句 */
  protected def renderOrderBy(orderBy: OrderByClause): RenderedSQL = {
    val es = renderExpr(orderBy.expr)
    val dir = orderBy.direction match {
      case SortDirection.Asc  => "ASC"
      case SortDirection.Desc => "DESC"
    }
    val nulls = orderBy.nullsHandling match {
      case NullsHandling.Default    => ""
      case NullsHandling.NullsFirst => " NULLS FIRST"
      case NullsHandling.NullsLast  => " NULLS LAST"
    }
    RenderedSQL(s"${es.sql} $dir$nulls", es.params)
  }

  /** 渲染数据类型 */
  protected def renderDataType(dt: DataType): String

  /** 渲染列定义 (用于CREATE TABLE和ALTER TABLE) */
  protected def renderColumnDef(col: ColumnDef): String = {
    val name = quoteIdentifier(col.name)
    val dataType = renderDataType(col.dataType)
    val nullable = if col.nullable then "" else " NOT NULL"
    val autoInc = renderAutoIncrement(col.autoIncrement, col.dataType)
    val default = col.defaultValue.map { v =>
      val vs = renderExpr(v)
      s" DEFAULT ${vs.sql}"
    }.getOrElse("")
    s"$name $dataType$nullable$autoInc$default"
  }

  /** 渲染自增属性 (不同方言有不同语法) */
  protected def renderAutoIncrement(autoIncrement: Boolean, dataType: DataType): String = {
    if !autoIncrement then ""
    else name match {
      case "PostgreSQL" => ""  // PostgreSQL uses SERIAL type
      case "MySQL" | "H2" | "SQLite" => " AUTO_INCREMENT"
      case _ => ""
    }
  }
}

/** 不支持的特性错误 */
case class UnsupportedFeatureError(
  features: Set[Feature],
  dialectName: String
) extends Exception(
  s"Dialect $dialectName does not support: ${features.map(_.toString).mkString(", ")}"
)
