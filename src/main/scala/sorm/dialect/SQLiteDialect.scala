package sorm.dialect

import sorm.ast.*

/** SQLite 数据库方言实现 */
object SQLiteDialect extends Dialect {

  val name: String = "SQLite"

  val supportedFeatures: Set[Feature] = Set(
    Feature.Returning,            // RETURNING clause supported (SQLite 3.35.0+)
    Feature.LimitOffset,          // LIMIT/OFFSET supported
    Feature.AutoIncrement,        // AUTOINCREMENT supported
    Feature.OnConflictDoUpdate,   // ON CONFLICT ... DO UPDATE
    Feature.OnConflictDoNothing   // ON CONFLICT ... DO NOTHING
    // Note: SQLite does not support NULLS FIRST/LAST
  )

  override def quoteIdentifier(name: String): String = s""""$name""""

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

    // ORDER BY (without NULLS FIRST/LAST)
    if stmt.orderBy.nonEmpty then
      sb.append(" ORDER BY ")
      val orderRendered = stmt.orderBy.map { orderBy =>
        if orderBy.nullsHandling != NullsHandling.Default then
          throw new UnsupportedOperationException("SQLite does not support NULLS FIRST/LAST")
        val es = renderExpr(orderBy.expr)
        val dir = orderBy.direction match {
          case SortDirection.Asc  => "ASC"
          case SortDirection.Desc => "DESC"
        }
        RenderedSQL(s"${es.sql} $dir", es.params)
      }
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

    // ON CONFLICT clause
    stmt.upsert.foreach {
      case UpsertClause.OnConflict(conflictColumns, action) =>
        sb.append(" ON CONFLICT (")
        sb.append(conflictColumns.map(quoteIdentifier).mkString(", "))
        sb.append(")")

        action match {
          case ConflictAction.DoNothing =>
            sb.append(" DO NOTHING")

          case ConflictAction.DoUpdate(assignments) =>
            sb.append(" DO UPDATE SET ")
            val assignmentStrs = assignments.map { case (col, expr) =>
              val es = renderExpr(expr)
              params ++= es.params
              s"${quoteIdentifier(col)} = ${es.sql}"
            }
            sb.append(assignmentStrs.mkString(", "))
        }

      case UpsertClause.OnDuplicateKeyUpdate(_) =>
        throw new UnsupportedOperationException(
          "SQLite does not support ON DUPLICATE KEY UPDATE. Use ON CONFLICT instead."
        )
    }

    // RETURNING clause (SQLite 3.35.0+)
    stmt.returning.foreach { cols =>
      sb.append(" RETURNING ")
      sb.append(cols.map(quoteIdentifier).mkString(", "))
    }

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

    // RETURNING
    stmt.returning.foreach { cols =>
      sb.append(" RETURNING ")
      sb.append(cols.map(quoteIdentifier).mkString(", "))
    }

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

    // RETURNING
    stmt.returning.foreach { cols =>
      sb.append(" RETURNING ")
      sb.append(cols.map(quoteIdentifier).mkString(", "))
    }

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
      val autoIncStr = if col.autoIncrement then " AUTOINCREMENT" else ""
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
    case DataType.Integer                   => "INTEGER"
    case DataType.BigInt                    => "INTEGER"  // SQLite stores all integers as INTEGER
    case DataType.Double                    => "REAL"
    case DataType.Decimal(precision, scale) => "REAL"     // SQLite doesn't have DECIMAL
    case DataType.Varchar(length)           => "TEXT"
    case DataType.Text                      => "TEXT"
    case DataType.Boolean                   => "INTEGER"  // SQLite uses 0/1 for boolean
    case DataType.Timestamptz               => "TEXT"     // SQLite stores dates as TEXT
    case DataType.Uuid                      => "TEXT"
    case DataType.Bytea                     => "BLOB"
  }

  /** 渲染默认值 */
  def renderDefault(dv: DefaultValue): String = dv match {
    case DefaultValue.StringLiteral(s)  => s"'${s.replace("'", "''")}'"
    case DefaultValue.IntLiteral(i)     => i.toString
    case DefaultValue.LongLiteral(l)    => l.toString
    case DefaultValue.DoubleLiteral(d)  => d.toString
    case DefaultValue.DecimalLiteral(d) => d.toString
    case DefaultValue.BooleanLiteral(b) => if b then "1" else "0"  // SQLite uses 1/0 for boolean
    case DefaultValue.CurrentTimestamp  => "CURRENT_TIMESTAMP"
    case DefaultValue.RandomUuid        =>
      // SQLite 不支持原生 UUID 生成，需要用户提供
      throw new UnsupportedOperationException("SQLite does not support UUID generation. Provide value from application.")
    case DefaultValue.Raw(sql)          => sql  // DB 原始值，直接返回
  }

  // ========== SQLite 特定类型解析 ==========

  // SQLite 使用动态类型系统，类型亲和性规则决定存储类型
  // 参考：https://www.sqlite.org/datatype3.html
  override protected def parseSpecial(normalized: String): DataType = {
    // SQLite 类型亲和性规则
    if normalized.contains("INT") then
      DataType.Integer
    else if normalized.contains("CHAR") || normalized.contains("CLOB") || normalized.contains("TEXT") then
      DataType.Text
    else if normalized.contains("BLOB") || normalized.isEmpty then
      DataType.Bytea
    else if normalized.contains("REAL") || normalized.contains("FLOA") || normalized.contains("DOUB") then
      DataType.Double
    else
      // NUMERIC 亲和性，映射为 Decimal
      DataType.Decimal(10, 2)
  }

  // ========== SQLite 特定：ILIKE 不支持 ==========

  override protected def renderBinaryOperator(op: BinaryOperator): String = op match {
    case BinaryOperator.ILike =>
      throw new UnsupportedOperationException("SQLite does not support ILIKE. Use LOWER() with LIKE instead.")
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
        // SQLite 3.35.0+ supports DROP COLUMN
        RenderedSQL.sql(s"ALTER TABLE $tableName DROP COLUMN ${quoteIdentifier(colName)}")

      case AlterColumnOp(column) =>
        // SQLite does not support ALTER COLUMN - requires table rebuild
        throw new UnsupportedOperationException(
          "SQLite does not support ALTER COLUMN. Table rebuild required."
        )

      case AddPrimaryKeyOp(columns) =>
        // SQLite does not support adding primary key to existing table
        throw new UnsupportedOperationException(
          "SQLite does not support adding PRIMARY KEY to existing table. Table rebuild required."
        )

      case DropPrimaryKeyOp() =>
        // SQLite does not support dropping primary key
        throw new UnsupportedOperationException(
          "SQLite does not support dropping PRIMARY KEY. Table rebuild required."
        )
    }
  }

  override def renderDropTable(stmt: DropTableStmt): RenderedSQL = {
    val ifExists = if stmt.ifExists then "IF EXISTS " else ""
    RenderedSQL.sql(s"DROP TABLE $ifExists${quoteIdentifier(stmt.table)}")
  }

  override def renderTruncateTable(stmt: TruncateTableStmt): RenderedSQL = {
    // SQLite does not have TRUNCATE, use DELETE instead
    RenderedSQL.sql(s"DELETE FROM ${quoteIdentifier(stmt.table)}")
  }

  override def renderCreateIndex(stmt: CreateIndexStmt): RenderedSQL = {
    val ifNotExists = if stmt.ifNotExists then "IF NOT EXISTS " else ""
    val unique = if stmt.unique then "UNIQUE " else ""
    val cols = stmt.columns.map(quoteIdentifier).mkString(", ")
    RenderedSQL.sql(
      s"CREATE ${unique}INDEX $ifNotExists${quoteIdentifier(stmt.name)} ON ${quoteIdentifier(stmt.table)} ($cols)"
    )
  }

  override def renderDropIndex(stmt: DropIndexStmt): RenderedSQL = {
    val ifExists = if stmt.ifExists then "IF EXISTS " else ""
    RenderedSQL.sql(s"DROP INDEX $ifExists${quoteIdentifier(stmt.name)}")
  }
}
