package sorm.dialect

import sorm.ast.*

/** SQL 方言 trait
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
trait Dialect {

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

  /** 渲染默认值为 SQL 字符串 */
  def renderDefault(dv: DefaultValue): String

  /** 解析数据库返回的默认值字符串为 DefaultValue
    *
    * 将 JDBC metadata 返回的默认值字符串解析为类型化的 DefaultValue。
    * 这样 SchemaDiff.compare 可以直接比较 DefaultValue，不需要 dialect。
    *
    * @param raw 数据库返回的默认值字符串
    * @return 类型化的 DefaultValue
    */
  def parseDefaultValue(raw: String): DefaultValue = {
    val normalized = raw.trim.toUpperCase
    // 去除 PostgreSQL 类型后缀: 'value'::type -> 'value'
    val withoutTypeCast = raw.trim.replaceAll("::.*$", "")

    // 检查函数/关键字
    if (normalized.contains("CURRENT_TIMESTAMP") ||
        normalized.contains("NOW()") ||
        normalized == "CURRENT_TIMESTAMP()") {
      DefaultValue.CurrentTimestamp
    }
    else if (normalized.contains("GEN_RANDOM_UUID") ||
             normalized.contains("RANDOM_UUID") ||
             normalized == "UUID()") {
      DefaultValue.RandomUuid
    }
    // 布尔值
    else if (normalized == "TRUE" || normalized == "1" || normalized == "'T'" || normalized == "B'1'") {
      DefaultValue.BooleanLiteral(true)
    }
    else if (normalized == "FALSE" || normalized == "0" || normalized == "'F'" || normalized == "B'0'") {
      DefaultValue.BooleanLiteral(false)
    }
    // 字符串字面量 'xxx'
    else if (withoutTypeCast.startsWith("'") && withoutTypeCast.endsWith("'")) {
      val content = withoutTypeCast.substring(1, withoutTypeCast.length - 1).replace("''", "'")
      DefaultValue.StringLiteral(content)
    }
    // 数字字面量
    else if (normalized.matches("-?\\d+")) {
      val num = raw.trim.toLong
      if (num >= Int.MinValue && num <= Int.MaxValue) {
        DefaultValue.IntLiteral(num.toInt)
      } else {
        DefaultValue.LongLiteral(num)
      }
    }
    else if (normalized.matches("-?\\d+\\.\\d+")) {
      val d = BigDecimal(raw.trim)
      if (d.scale == 0) {
        DefaultValue.DoubleLiteral(d.toDouble)
      } else {
        DefaultValue.DecimalLiteral(d)
      }
    }
    // 无法解析，保留为 Raw
    else {
      DefaultValue.Raw(raw)
    }
  }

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

  // ========== 数据类型解析 ==========

  /** 简单类型映射表 (不带参数的类型，子类可覆盖扩展) */
  protected def simpleTypeMap: Map[String, DataType] = Dialect.commonSimpleTypeMap

  /** 从数据库元数据的类型字符串解析为 DataType
    *
    * 解析分三个阶段：
    * 1. 从 simpleTypeMap 精确匹配
    * 2. 处理带参数的类型 (VARCHAR, DECIMAL 等)
    * 3. 调用 parseSpecial 处理方言特定类型
    */
  def parseDataType(sqlTypeStr: String): DataType = {
    val normalized = sqlTypeStr.toUpperCase.trim

    // 阶段 1: 从 Map 精确匹配
    simpleTypeMap.get(normalized) match {
      case Some(dt) => dt
      case None =>
        // 阶段 2: 处理带参数的类型
        parseParameterizedType(normalized).getOrElse {
          // 阶段 3: 方言特定类型
          parseSpecial(normalized)
        }
    }
  }

  /** 解析带参数的类型 (VARCHAR(n), DECIMAL(p,s) 等)
    * 子类可覆盖添加更多带参数类型的处理
    */
  protected def parseParameterizedType(normalized: String): Option[DataType] = {
    if normalized.startsWith("VARCHAR") || normalized.startsWith("CHARACTER VARYING") then
      Some(parseVarchar(normalized))
    else if normalized.startsWith("CHAR(") && !normalized.contains("VARYING") then
      Some(parseChar(normalized))
    else if normalized.startsWith("DECIMAL") || normalized.startsWith("NUMERIC") then
      Some(parseDecimal(normalized))
    else if normalized.contains("TIMESTAMP") then
      Some(parseTimestamp(normalized))
    else
      None
  }

  /** 解析 VARCHAR 类型，子类可覆盖 */
  protected def parseVarchar(normalized: String): DataType = {
    val len = Dialect.extractLength(normalized).getOrElse(255)
    DataType.Varchar(len)
  }

  /** 解析 CHAR 类型，子类可覆盖 */
  protected def parseChar(normalized: String): DataType = {
    val len = Dialect.extractLength(normalized).getOrElse(1)
    if len == 36 then DataType.Uuid  // CHAR(36) 通常是 UUID
    else DataType.Varchar(len)
  }

  /** 解析 DECIMAL/NUMERIC 类型，子类可覆盖 */
  protected def parseDecimal(normalized: String): DataType = {
    val (p, s) = Dialect.extractPrecisionScale(normalized).getOrElse((10, 2))
    DataType.Decimal(p, s)
  }

  /** 解析 TIMESTAMP 类型，子类可覆盖
    * 简化后统一映射到 Timestamptz (带时区)
    */
  protected def parseTimestamp(normalized: String): DataType = {
    // 简化后所有时间戳都映射到 Timestamptz
    DataType.Timestamptz
  }

  /** 解析方言特定的类型，默认抛异常
    * 子类应覆盖此方法处理特有类型
    */
  protected def parseSpecial(normalized: String): DataType = {
    throw new IllegalArgumentException(s"Unknown SQL type: '$normalized' in dialect $name")
  }

  /** 渲染列定义 (用于CREATE TABLE和ALTER TABLE) */
  protected def renderColumnDef(col: ColumnDef): String = {
    val name = quoteIdentifier(col.name)
    val dataType = renderDataType(col.dataType)
    val nullable = if col.nullable then "" else " NOT NULL"
    val autoInc = renderAutoIncrement(col.autoIncrement, col.dataType)
    val default = col.defaultValue.map { dv =>
      s" DEFAULT ${renderDefault(dv)}"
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

  // ========== Schema 读取 ==========

  /** Schema 模式名 (PostgreSQL: "public", 其他: null)
    * 子类可覆盖
    */
  def schemaPattern: String | Null = null

  /** 从数据库读取表 schema
    *
    * 默认实现使用 JDBC DatabaseMetaData
    * 注意：defaultValue 会设为 None (因为 DB 返回字符串难以解析回 DefaultValue enum)
    *
    * @param conn JDBC 连接
    * @param tableName 表名
    * @return 表定义，如果表不存在则返回 None
    */
  def readTableSchema(conn: java.sql.Connection, tableName: String): Option[sorm.schema.TableDef] = {
    import sorm.schema.{TableDef, ColumnDef, IndexDef}

    val metaData = conn.getMetaData
    val catalog = conn.getCatalog

    // 检查表是否存在 - 尝试原始名称和大写名称
    def tableExists(name: String): Boolean = {
      val tables = metaData.getTables(catalog, schemaPattern, name, Array("TABLE"))
      val exists = tables.next()
      tables.close()
      exists
    }

    val actualTableName = if tableExists(tableName) then tableName
      else if tableExists(tableName.toUpperCase) then tableName.toUpperCase
      else return None

    // 读取列
    def readColumns(tblName: String): List[ColumnDef] = {
      val columnsRs = metaData.getColumns(catalog, schemaPattern, tblName, null)
      var columns = List.empty[ColumnDef]
      while (columnsRs.next()) {
        val colName = columnsRs.getString("COLUMN_NAME")
        val typeName = columnsRs.getString("TYPE_NAME")
        val nullable = columnsRs.getInt("NULLABLE") != java.sql.DatabaseMetaData.columnNoNulls
        val autoInc = columnsRs.getString("IS_AUTOINCREMENT") == "YES"
        val defaultStr = Option(columnsRs.getString("COLUMN_DEF"))
        // 解析为类型化的 DefaultValue，便于直接比较
        val defaultValue = defaultStr.map(parseDefaultValue)
        columns = columns :+ ColumnDef(
          name = colName,
          dataType = parseDataType(typeName),
          nullable = nullable,
          autoIncrement = autoInc,
          defaultValue = defaultValue
        )
      }
      columnsRs.close()
      columns
    }

    var columns = readColumns(actualTableName)
    // 如果没有列，尝试大写表名
    if columns.isEmpty then
      columns = readColumns(actualTableName.toUpperCase)

    if columns.isEmpty then return None

    // 读取主键
    def readPrimaryKey(tblName: String): List[(String, Int)] = {
      val pkRs = metaData.getPrimaryKeys(catalog, schemaPattern, tblName)
      var pkColumns = List.empty[(String, Int)]
      while (pkRs.next()) {
        val colName = pkRs.getString("COLUMN_NAME")
        val keySeq = pkRs.getInt("KEY_SEQ")
        pkColumns = pkColumns :+ (colName, keySeq)
      }
      pkRs.close()
      pkColumns
    }

    var pkColumns = readPrimaryKey(actualTableName)
    if pkColumns.isEmpty then
      pkColumns = readPrimaryKey(actualTableName.toUpperCase)

    val primaryKey = if pkColumns.nonEmpty then
      Some(pkColumns.sortBy(_._2).map(_._1))
    else None

    // 读取索引
    def readIndexes(tblName: String): Map[String, (Boolean, List[(String, Int)])] = {
      val idxRs = metaData.getIndexInfo(catalog, schemaPattern, tblName, false, false)
      var indexMap = Map.empty[String, (Boolean, List[(String, Int)])]
      while (idxRs.next()) {
        val idxName = Option(idxRs.getString("INDEX_NAME")).getOrElse("")
        if (idxName.nonEmpty && !idxName.toUpperCase.contains("PRIMARY")) {
          val unique = !idxRs.getBoolean("NON_UNIQUE")
          val colName = idxRs.getString("COLUMN_NAME")
          val ordinal = idxRs.getInt("ORDINAL_POSITION")
          val existing = indexMap.getOrElse(idxName, (unique, List.empty))
          indexMap = indexMap + (idxName -> (unique, existing._2 :+ (colName, ordinal)))
        }
      }
      idxRs.close()
      indexMap
    }

    var indexMap = readIndexes(actualTableName)
    if indexMap.isEmpty then
      indexMap = readIndexes(actualTableName.toUpperCase)

    val indexes = indexMap.map { case (name, (unique, cols)) =>
      IndexDef(name, cols.sortBy(_._2).map(_._1), unique)
    }.toList

    Some(TableDef(actualTableName, columns, primaryKey, indexes))
  }
}

/** Dialect 伴生对象，包含通用类型映射和辅助方法 */
object Dialect {
  /** 通用的简单类型映射表 (不带参数的类型)
    *
    * 简化后的 DataType 只有 9 种：
    * Integer, BigInt, Double, Decimal, Varchar, Text, Boolean, Timestamptz, Uuid, Bytea
    */
  val commonSimpleTypeMap: Map[String, DataType] = Map(
    // Integer types → Integer 或 BigInt
    "TINYINT" -> DataType.Integer,
    "INT1" -> DataType.Integer,
    "SMALLINT" -> DataType.Integer,
    "INT2" -> DataType.Integer,
    "INT" -> DataType.Integer,
    "INTEGER" -> DataType.Integer,
    "INT4" -> DataType.Integer,
    "BIGINT" -> DataType.BigInt,
    "INT8" -> DataType.BigInt,

    // Floating point → Double
    "FLOAT" -> DataType.Double,
    "REAL" -> DataType.Double,
    "FLOAT4" -> DataType.Double,
    "DOUBLE" -> DataType.Double,
    "DOUBLE PRECISION" -> DataType.Double,
    "FLOAT8" -> DataType.Double,

    // Boolean
    "BOOLEAN" -> DataType.Boolean,
    "BOOL" -> DataType.Boolean,
    "BIT" -> DataType.Boolean,

    // Text
    "TEXT" -> DataType.Text,
    "CLOB" -> DataType.Text,

    // Timestamp with timezone
    "TIMESTAMPTZ" -> DataType.Timestamptz,
    "TIMESTAMP WITH TIME ZONE" -> DataType.Timestamptz,

    // UUID
    "UUID" -> DataType.Uuid,

    // Binary
    "BLOB" -> DataType.Bytea,
    "BYTEA" -> DataType.Bytea,
    "BINARY" -> DataType.Bytea
  )

  /** 提取类型参数中的长度，如 VARCHAR(255) -> 255 */
  def extractLength(s: String): Option[Int] = {
    val regex = """.*\((\d+)\).*""".r
    s match {
      case regex(len) => Some(len.toInt)
      case _ => None
    }
  }

  /** 提取 DECIMAL(p, s) 中的精度和小数位 */
  def extractPrecisionScale(s: String): Option[(Int, Int)] = {
    val regex = """.*\((\d+)\s*,\s*(\d+)\).*""".r
    val regex2 = """.*\((\d+)\).*""".r
    s match {
      case regex(p, sc) => Some((p.toInt, sc.toInt))
      case regex2(p) => Some((p.toInt, 0))
      case _ => None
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
