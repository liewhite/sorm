package sorm.dialect

import sorm.ast.*

/** MySQL 数据库方言实现 */
object MySQLDialect extends Dialect {

  val name: String = "MySQL"

  val supportedFeatures: Set[Feature] = Set(
    Feature.NullsFirstLast,        // MySQL 8.0+ supports NULLS FIRST/LAST
    Feature.LimitOffset,           // LIMIT/OFFSET supported
    Feature.AutoIncrement,         // AUTO_INCREMENT supported
    Feature.OnDuplicateKeyUpdate   // ON DUPLICATE KEY UPDATE
    // Note: MySQL does not support RETURNING clause
  )

  override def quoteIdentifier(name: String): String = s"`$name`"

  // ========== SELECT ==========

  override def renderSelect(stmt: SelectStmt): RenderedSQL = {
    val sb = new StringBuilder
    val params = collection.mutable.ListBuffer[Any]()

    // SELECT [DISTINCT]
    sb.append("SELECT ")
    if stmt.distinct then sb.append("DISTINCT ")

    // columns
    val columnsRendered = stmt.columns.map(renderSelectColumn)
    sb.append(columnsRendered.map(_.sql).mkString(", "))
    params ++= columnsRendered.flatMap(_.params)

    // FROM
    sb.append(" FROM ")
    val fromRendered = renderFrom(stmt.from)
    sb.append(fromRendered.sql)
    params ++= fromRendered.params

    // WHERE
    stmt.where.foreach { w =>
      sb.append(" WHERE ")
      val ws = renderExpr(w)
      sb.append(ws.sql)
      params ++= ws.params
    }

    // GROUP BY
    if stmt.groupBy.nonEmpty then
      sb.append(" GROUP BY ")
      sb.append(stmt.groupBy.map(c => quoteIdentifier(c.name)).mkString(", "))

    // HAVING
    stmt.having.foreach { h =>
      sb.append(" HAVING ")
      val hs = renderExpr(h)
      sb.append(hs.sql)
      params ++= hs.params
    }

    // ORDER BY
    if stmt.orderBy.nonEmpty then
      sb.append(" ORDER BY ")
      val orderRendered = stmt.orderBy.map(renderOrderBy)
      sb.append(orderRendered.map(_.sql).mkString(", "))
      params ++= orderRendered.flatMap(_.params)

    // LIMIT / OFFSET
    stmt.limit.foreach(n => sb.append(s" LIMIT $n"))
    stmt.offset.foreach(n => sb.append(s" OFFSET $n"))

    RenderedSQL(sb.toString, params.toList)
  }

  // ========== INSERT ==========

  override def renderInsert(stmt: InsertStmt): RenderedSQL = {
    val sb = new StringBuilder
    val params = collection.mutable.ListBuffer[Any]()

    sb.append("INSERT INTO ")
    sb.append(quoteIdentifier(stmt.table))

    // columns
    if stmt.columns.nonEmpty then
      sb.append(" (")
      sb.append(stmt.columns.map(quoteIdentifier).mkString(", "))
      sb.append(")")

    // VALUES
    sb.append(" VALUES ")
    val valuesStr = stmt.values.map { row =>
      val rowRendered = row.map(renderExpr)
      params ++= rowRendered.flatMap(_.params)
      s"(${rowRendered.map(_.sql).mkString(", ")})"
    }.mkString(", ")
    sb.append(valuesStr)

    // ON DUPLICATE KEY UPDATE clause
    stmt.upsert.foreach {
      case UpsertClause.OnDuplicateKeyUpdate(assignments) =>
        sb.append(" ON DUPLICATE KEY UPDATE ")
        val assignmentStrs = assignments.map { case (col, expr) =>
          val es = renderExpr(expr)
          params ++= es.params
          s"${quoteIdentifier(col)} = ${es.sql}"
        }
        sb.append(assignmentStrs.mkString(", "))

      case UpsertClause.OnConflict(_, _) =>
        throw new UnsupportedOperationException(
          "MySQL does not support ON CONFLICT. Use ON DUPLICATE KEY UPDATE instead."
        )
    }

    // RETURNING not supported in MySQL
    if stmt.returning.isDefined then
      throw new UnsupportedOperationException(
        "MySQL does not support RETURNING clause. Use LAST_INSERT_ID() instead."
      )

    RenderedSQL(sb.toString, params.toList)
  }

  // ========== UPDATE ==========

  override def renderUpdate(stmt: UpdateStmt): RenderedSQL = {
    val sb = new StringBuilder
    val params = collection.mutable.ListBuffer[Any]()

    sb.append("UPDATE ")
    sb.append(quoteIdentifier(stmt.table))
    sb.append(" SET ")

    // assignments
    val assignmentStrs = stmt.assignments.map { case (col, expr) =>
      val es = renderExpr(expr)
      params ++= es.params
      s"${quoteIdentifier(col)} = ${es.sql}"
    }
    sb.append(assignmentStrs.mkString(", "))

    // WHERE
    stmt.where.foreach { w =>
      sb.append(" WHERE ")
      val ws = renderExpr(w)
      sb.append(ws.sql)
      params ++= ws.params
    }

    // RETURNING not supported in MySQL
    if stmt.returning.isDefined then
      throw new UnsupportedOperationException("MySQL does not support RETURNING clause in UPDATE")

    RenderedSQL(sb.toString, params.toList)
  }

  // ========== DELETE ==========

  override def renderDelete(stmt: DeleteStmt): RenderedSQL = {
    val sb = new StringBuilder
    val params = collection.mutable.ListBuffer[Any]()

    sb.append("DELETE FROM ")
    sb.append(quoteIdentifier(stmt.table))

    // WHERE
    stmt.where.foreach { w =>
      sb.append(" WHERE ")
      val ws = renderExpr(w)
      sb.append(ws.sql)
      params ++= ws.params
    }

    // RETURNING not supported in MySQL
    if stmt.returning.isDefined then
      throw new UnsupportedOperationException("MySQL does not support RETURNING clause in DELETE")

    RenderedSQL(sb.toString, params.toList)
  }

  // ========== CREATE TABLE ==========

  override def renderCreateTable(stmt: CreateTableStmt): RenderedSQL = {
    val sb = new StringBuilder

    sb.append("CREATE TABLE ")
    if stmt.ifNotExists then sb.append("IF NOT EXISTS ")
    sb.append(quoteIdentifier(stmt.table))
    sb.append(" (\n")

    // columns
    val columnDefs = stmt.columns.map { col =>
      val dataTypeStr = renderDataType(col.dataType)
      val nullStr = if col.nullable then "" else " NOT NULL"
      val autoIncStr = if col.autoIncrement then " AUTO_INCREMENT" else ""
      val defaultStr = col.defaultValue.map { dv =>
        s" DEFAULT ${renderDefault(dv)}"
      }.getOrElse("")
      s"  ${quoteIdentifier(col.name)} $dataTypeStr$nullStr$autoIncStr$defaultStr"
    }
    sb.append(columnDefs.mkString(",\n"))

    // primary key
    stmt.primaryKey.foreach { pk =>
      sb.append(",\n  PRIMARY KEY (")
      sb.append(pk.map(quoteIdentifier).mkString(", "))
      sb.append(")")
    }

    sb.append("\n)")

    RenderedSQL.sql(sb.toString)
  }

  // ========== 数据类型 ==========

  override protected def renderDataType(dt: DataType): String = dt match {
    case DataType.Integer                   => "INT"
    case DataType.BigInt                    => "BIGINT"
    case DataType.Double                    => "DOUBLE"
    case DataType.Decimal(precision, scale) => s"DECIMAL($precision, $scale)"
    case DataType.Varchar(length)           => s"VARCHAR($length)"
    case DataType.Text                      => "TEXT"
    case DataType.Boolean                   => "BOOLEAN"
    case DataType.Timestamptz               => "TIMESTAMP"  // MySQL doesn't have separate type
    case DataType.Uuid                      => "CHAR(36)"   // MySQL stores UUID as CHAR
    case DataType.Bytea                     => "BLOB"
  }

  /** 渲染默认值 */
  def renderDefault(dv: DefaultValue): String = dv match {
    case DefaultValue.StringLiteral(s)  => s"'${s.replace("'", "''")}'"
    case DefaultValue.IntLiteral(i)     => i.toString
    case DefaultValue.LongLiteral(l)    => l.toString
    case DefaultValue.DoubleLiteral(d)  => d.toString
    case DefaultValue.DecimalLiteral(d) => d.toString
    case DefaultValue.BooleanLiteral(b) => if b then "1" else "0"  // MySQL uses 1/0 for boolean
    case DefaultValue.CurrentTimestamp  => "CURRENT_TIMESTAMP"
    case DefaultValue.RandomUuid        => "UUID()"
    case DefaultValue.Raw(sql)          => sql  // DB 原始值，直接返回
  }

  // ========== MySQL 特定类型解析 ==========

  override protected def simpleTypeMap: Map[String, DataType] =
    super.simpleTypeMap ++ Map(
      // MySQL 特有的类型
      "MEDIUMINT" -> DataType.Integer,
      "TINYTEXT" -> DataType.Text,
      "MEDIUMTEXT" -> DataType.Text,
      "LONGTEXT" -> DataType.Text,
      "TINYBLOB" -> DataType.Bytea,
      "MEDIUMBLOB" -> DataType.Bytea,
      "LONGBLOB" -> DataType.Bytea,
      "YEAR" -> DataType.Integer,
      "DATETIME" -> DataType.Timestamptz,
      "ENUM" -> DataType.Varchar(255),
      "SET" -> DataType.Varchar(255)
    )

  override protected def parseParameterizedType(normalized: String): Option[DataType] = {
    // MySQL 特殊处理：UNSIGNED 类型
    if normalized.contains("UNSIGNED") then
      val base = normalized.replace("UNSIGNED", "").trim
      if base.startsWith("TINYINT") then Some(DataType.Integer)
      else if base.startsWith("SMALLINT") then Some(DataType.Integer)
      else if base.startsWith("MEDIUMINT") || base.startsWith("INT") then Some(DataType.BigInt)
      else if base.startsWith("BIGINT") then Some(DataType.Decimal(20, 0))
      else super.parseParameterizedType(base)
    // MySQL ZEROFILL
    else if normalized.contains("ZEROFILL") then
      super.parseParameterizedType(normalized.replace("ZEROFILL", "").trim)
    // MySQL 特有的 INT(n) 显示宽度
    else if normalized.matches("INT\\(\\d+\\)") then
      Some(DataType.Integer)
    else
      super.parseParameterizedType(normalized)
  }

  override protected def parseSpecial(normalized: String): DataType = {
    // MySQL 没有更多特殊类型，返回 fallback
    DataType.Varchar(255)
  }

  // ========== MySQL 特定：ILIKE 不支持 ==========

  override protected def renderBinaryOperator(op: BinaryOperator): String = op match {
    case BinaryOperator.ILike =>
      throw new UnsupportedOperationException("MySQL does not support ILIKE. Use LOWER() with LIKE instead.")
    case other => super.renderBinaryOperator(other)
  }

  // ========== DDL 操作 ==========

  override def renderAlterTable(stmt: AlterTableStmt): RenderedSQL = {
    val tableName = quoteIdentifier(stmt.table)

    stmt.operation match {
      case AddColumnOp(column) =>
        val colDef = renderColumnDef(column)
        RenderedSQL.sql(s"ALTER TABLE $tableName ADD COLUMN $colDef")

      case DropColumnOp(colName) =>
        RenderedSQL.sql(s"ALTER TABLE $tableName DROP COLUMN ${quoteIdentifier(colName)}")

      case AlterColumnOp(column) =>
        // MySQL uses MODIFY COLUMN
        val colName = quoteIdentifier(column.name)
        val dataType = renderDataType(column.dataType)
        val nullStr = if column.nullable then "NULL" else "NOT NULL"
        RenderedSQL.sql(s"ALTER TABLE $tableName MODIFY COLUMN $colName $dataType $nullStr")

      case AddPrimaryKeyOp(columns) =>
        val cols = columns.map(quoteIdentifier).mkString(", ")
        RenderedSQL.sql(s"ALTER TABLE $tableName ADD PRIMARY KEY ($cols)")

      case DropPrimaryKeyOp() =>
        RenderedSQL.sql(s"ALTER TABLE $tableName DROP PRIMARY KEY")
    }
  }

  override def renderDropTable(stmt: DropTableStmt): RenderedSQL = {
    val ifExists = if stmt.ifExists then "IF EXISTS " else ""
    RenderedSQL.sql(s"DROP TABLE $ifExists${quoteIdentifier(stmt.table)}")
  }

  override def renderTruncateTable(stmt: TruncateTableStmt): RenderedSQL = {
    RenderedSQL.sql(s"TRUNCATE TABLE ${quoteIdentifier(stmt.table)}")
  }

  override def renderCreateIndex(stmt: CreateIndexStmt): RenderedSQL = {
    // MySQL does not support IF NOT EXISTS for CREATE INDEX
    val unique = if stmt.unique then "UNIQUE " else ""
    val cols = stmt.columns.map(quoteIdentifier).mkString(", ")
    RenderedSQL.sql(
      s"CREATE ${unique}INDEX ${quoteIdentifier(stmt.name)} ON ${quoteIdentifier(stmt.table)} ($cols)"
    )
  }

  override def renderDropIndex(stmt: DropIndexStmt): RenderedSQL = {
    // MySQL requires table name in DROP INDEX
    val tableName = stmt.table.getOrElse(
      throw new IllegalArgumentException("MySQL requires table name for DROP INDEX")
    )
    RenderedSQL.sql(s"DROP INDEX ${quoteIdentifier(stmt.name)} ON ${quoteIdentifier(tableName)}")
  }
}
