package sorm.dialect

import sorm.ast.*

/** PostgreSQL 数据库方言实现 */
object PostgresDialect extends Dialect {

  val name: String = "PostgreSQL"

  val supportedFeatures: Set[Feature] = Set(
    Feature.Returning,            // RETURNING clause supported
    Feature.NullsFirstLast,       // NULLS FIRST/LAST supported
    Feature.LimitOffset,          // LIMIT/OFFSET supported
    Feature.SerialType,           // SERIAL/BIGSERIAL types
    Feature.OnConflictDoUpdate,   // ON CONFLICT ... DO UPDATE
    Feature.OnConflictDoNothing   // ON CONFLICT ... DO NOTHING
  )

  // PostgreSQL 使用 "public" schema
  override def schemaPattern: String | Null = "public"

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
          "PostgreSQL does not support ON DUPLICATE KEY UPDATE. Use ON CONFLICT instead."
        )
    }

    // RETURNING clause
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
      val autoIncStr = if col.autoIncrement then
        // PostgreSQL uses SERIAL/BIGSERIAL instead of AUTO_INCREMENT
        ""  // Type should already be SERIAL
      else ""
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
    case DataType.BigInt                    => "BIGINT"
    case DataType.Double                    => "DOUBLE PRECISION"
    case DataType.Decimal(precision, scale) => s"DECIMAL($precision, $scale)"
    case DataType.Varchar(length)           => s"VARCHAR($length)"
    case DataType.Text                      => "TEXT"
    case DataType.Boolean                   => "BOOLEAN"
    case DataType.Timestamptz               => "TIMESTAMP WITH TIME ZONE"
    case DataType.Uuid                      => "UUID"
    case DataType.Bytea                     => "BYTEA"
  }

  /** 渲染默认值 */
  def renderDefault(dv: DefaultValue): String = dv match {
    case DefaultValue.StringLiteral(s)  => s"'${s.replace("'", "''")}'"
    case DefaultValue.IntLiteral(i)     => i.toString
    case DefaultValue.LongLiteral(l)    => l.toString
    case DefaultValue.DoubleLiteral(d)  => d.toString
    case DefaultValue.DecimalLiteral(d) => d.toString
    case DefaultValue.BooleanLiteral(b) => if b then "TRUE" else "FALSE"
    case DefaultValue.CurrentTimestamp  => "CURRENT_TIMESTAMP"
    case DefaultValue.RandomUuid        => "gen_random_uuid()"
    case DefaultValue.Raw(sql)          => sql  // DB 原始值，直接返回
  }

  // ========== PostgreSQL 特定类型解析 ==========

  override protected def simpleTypeMap: Map[String, DataType] =
    super.simpleTypeMap ++ Map(
      // PostgreSQL 特有的类型
      "SERIAL" -> DataType.Integer,
      "SERIAL4" -> DataType.Integer,
      "BIGSERIAL" -> DataType.BigInt,
      "SERIAL8" -> DataType.BigInt,
      "SMALLSERIAL" -> DataType.Integer,
      "SERIAL2" -> DataType.Integer,
      "CHARACTER" -> DataType.Varchar(1),
      "BPCHAR" -> DataType.Varchar(255),  // blank-padded char
      "NAME" -> DataType.Varchar(63),     // PostgreSQL 内部类型
      "CITEXT" -> DataType.Text,
      "OID" -> DataType.BigInt,
      "MONEY" -> DataType.Decimal(19, 2),
      "INET" -> DataType.Varchar(45),
      "MACADDR" -> DataType.Varchar(17),
      "INTERVAL" -> DataType.Varchar(255),
      "XML" -> DataType.Text,
      "TIMETZ" -> DataType.Timestamptz
    )

  override protected def parseParameterizedType(normalized: String): Option[DataType] = {
    // PostgreSQL 数组类型
    if normalized.endsWith("[]") then
      Some(DataType.Text)  // 数组类型映射为 Text（简化处理）
    else if normalized.startsWith("CHARACTER(") then
      Some(parseChar(normalized))
    else
      super.parseParameterizedType(normalized)
  }

  override protected def parseSpecial(normalized: String): DataType = {
    // PostgreSQL 没有更多特殊类型，返回 fallback
    DataType.Varchar(255)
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
        // PostgreSQL requires separate statements for type and nullability
        val colName = quoteIdentifier(column.name)
        val dataType = renderDataType(column.dataType)
        val typeStmt = s"ALTER TABLE $tableName ALTER COLUMN $colName TYPE $dataType"
        val nullStmt = if column.nullable then
          s"ALTER TABLE $tableName ALTER COLUMN $colName DROP NOT NULL"
        else
          s"ALTER TABLE $tableName ALTER COLUMN $colName SET NOT NULL"
        RenderedSQL.sql(s"$typeStmt;\n$nullStmt")

      case AddPrimaryKeyOp(columns) =>
        val cols = columns.map(quoteIdentifier).mkString(", ")
        RenderedSQL.sql(s"ALTER TABLE $tableName ADD PRIMARY KEY ($cols)")

      case DropPrimaryKeyOp() =>
        // PostgreSQL uses constraint naming convention
        RenderedSQL.sql(s"ALTER TABLE $tableName DROP CONSTRAINT ${stmt.table}_pkey")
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
