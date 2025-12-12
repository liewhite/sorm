package sorm.query

import sorm.ast.*
import sorm.ast.SqlParam
import sorm.ast.SqlParam.*
import sorm.codec.Decoder
import sorm.dialect.{Dialect, RenderedSQL}
import sorm.connection.DbContext
import zio.*
import java.sql.{Connection, PreparedStatement, ResultSet, SQLException, Statement, Types}

/** JDBC 查询执行器 */
object QueryExecutor {

  // ========== SELECT 执行 ==========

  /** 执行 SELECT 语句 (无额外参数) */
  def executeSelect[T](
    stmt: SelectStmt,
    decoder: Decoder[T]
  ): ZIO[DbContext[Dialect], SQLException, List[T]] =
    executeSelectWithParams(stmt, Nil, decoder)

  /** 执行聚合查询，返回单个值
    *
    * 用于 AggregateQuery.execute - 聚合查询总是返回恰好一行
    */
  def executeAggregate[R](
    stmt: SelectStmt,
    decoder: Decoder[R]
  ): ZIO[DbContext[Dialect], SQLException, R] =
    ZIO.serviceWithZIO[DbContext[Dialect]] { ctx =>
      ctx.withConnection { conn =>
        val rendered = ctx.dialect.render(stmt)
        executeAggregateInternal(conn, rendered, decoder)
      }
    }

  /** 执行分组聚合查询，返回列表
    *
    * 用于 GroupedAggregateQuery.execute - 每个分组返回一行
    */
  def executeGroupedAggregate[R](
    stmt: SelectStmt,
    decoder: Decoder[R]
  ): ZIO[DbContext[Dialect], SQLException, List[R]] =
    executeSelect(stmt, decoder)  // 复用现有逻辑

  /** 执行 SELECT 语句 (带额外参数) */
  def executeSelectWithParams[T](
    stmt: SelectStmt,
    extraParams: List[SqlParam],
    decoder: Decoder[T]
  ): ZIO[DbContext[Dialect], SQLException, List[T]] =
    ZIO.serviceWithZIO[DbContext[Dialect]] { ctx =>
      ctx.withConnection { conn =>
        val rendered = ctx.dialect.render(stmt)
        executeQueryInternal(conn, rendered, extraParams, decoder)
      }
    }

  /** 执行任意 SQL 查询 */
  def executeQuery[T](
    sql: String,
    params: List[SqlParam],
    decoder: Decoder[T]
  ): ZIO[DbContext[Dialect], SQLException, List[T]] =
    ZIO.serviceWithZIO[DbContext[Dialect]] { ctx =>
      ctx.withConnection { conn =>
        executeQueryInternal(conn, RenderedSQL(sql, params), Nil, decoder)
      }
    }

  private def executeQueryInternal[T](
    conn: Connection,
    rendered: RenderedSQL,
    extraParams: List[SqlParam],
    decoder: Decoder[T]
  ): List[T] = {
    val allParams = rendered.params ++ extraParams
    val ps = conn.prepareStatement(rendered.sql)
    try {
      setParameters(ps, allParams)
      val rs = ps.executeQuery()
      try {
        val buffer = collection.mutable.ListBuffer[T]()
        while rs.next() do
          buffer += decoder.decode(rs, 0)
        buffer.toList
      } finally rs.close()
    } finally ps.close()
  }

  /** 执行聚合查询的内部实现，返回单个值 */
  private def executeAggregateInternal[R](
    conn: Connection,
    rendered: RenderedSQL,
    decoder: Decoder[R]
  ): R = {
    val ps = conn.prepareStatement(rendered.sql)
    try {
      setParameters(ps, rendered.params)
      val rs = ps.executeQuery()
      try {
        if rs.next() then decoder.decode(rs, 0)
        else throw new SQLException("Aggregate query returned no rows")
      } finally rs.close()
    } finally ps.close()
  }

  // ========== INSERT 执行 ==========

  /** 执行 INSERT 语句，返回影响的行数 */
  def executeInsert(stmt: InsertStmt): ZIO[DbContext[Dialect], SQLException, Long] =
    ZIO.serviceWithZIO[DbContext[Dialect]] { ctx =>
      ctx.withConnection { conn =>
        val rendered = ctx.dialect.renderInsert(stmt)
        executeUpdateInternal(conn, rendered)
      }
    }

  /** 执行 INSERT 并返回生成的键 */
  def executeInsertReturning[T](
    stmt: InsertStmt,
    decoder: Decoder[T]
  ): ZIO[DbContext[Dialect], SQLException, T] =
    ZIO.serviceWithZIO[DbContext[Dialect]] { ctx =>
      ctx.withConnection { conn =>
        val rendered = ctx.dialect.renderInsert(stmt)
        executeInsertReturningInternal(conn, rendered, decoder)
      }
    }

  /** 执行 INSERT 并返回可选的生成键 */
  def executeInsertReturningOption[T](
    stmt: InsertStmt,
    decoder: Decoder[T]
  ): ZIO[DbContext[Dialect], SQLException, Option[T]] =
    ZIO.serviceWithZIO[DbContext[Dialect]] { ctx =>
      ctx.withConnection { conn =>
        val rendered = ctx.dialect.renderInsert(stmt)
        executeInsertReturningOptionInternal(conn, rendered, decoder)
      }
    }

  private def executeInsertReturningInternal[T](
    conn: Connection,
    rendered: RenderedSQL,
    decoder: Decoder[T]
  ): T = {
    val ps = conn.prepareStatement(rendered.sql, Statement.RETURN_GENERATED_KEYS)
    try {
      setParameters(ps, rendered.params)
      ps.executeUpdate()
      val rs = ps.getGeneratedKeys
      try {
        if rs.next() then decoder.decode(rs, 0)
        else throw new SQLException("No generated keys returned")
      } finally rs.close()
    } finally ps.close()
  }

  private def executeInsertReturningOptionInternal[T](
    conn: Connection,
    rendered: RenderedSQL,
    decoder: Decoder[T]
  ): Option[T] = {
    val ps = conn.prepareStatement(rendered.sql, Statement.RETURN_GENERATED_KEYS)
    try {
      setParameters(ps, rendered.params)
      ps.executeUpdate()
      val rs = ps.getGeneratedKeys
      try {
        if rs.next() then Some(decoder.decode(rs, 0))
        else None
      } finally rs.close()
    } finally ps.close()
  }

  // ========== UPDATE 执行 ==========

  /** 执行 UPDATE 语句，返回影响的行数 */
  def executeUpdate(stmt: UpdateStmt): ZIO[DbContext[Dialect], SQLException, Long] =
    ZIO.serviceWithZIO[DbContext[Dialect]] { ctx =>
      ctx.withConnection { conn =>
        val rendered = ctx.dialect.renderUpdate(stmt)
        executeUpdateInternal(conn, rendered)
      }
    }

  // ========== DELETE 执行 ==========

  /** 执行 DELETE 语句，返回影响的行数 */
  def executeDelete(stmt: DeleteStmt): ZIO[DbContext[Dialect], SQLException, Long] =
    ZIO.serviceWithZIO[DbContext[Dialect]] { ctx =>
      ctx.withConnection { conn =>
        val rendered = ctx.dialect.renderDelete(stmt)
        executeUpdateInternal(conn, rendered)
      }
    }

  // ========== DDL 执行 ==========

  /** 执行 CREATE TABLE 语句 */
  def executeCreateTable(stmt: CreateTableStmt): ZIO[DbContext[Dialect], SQLException, Unit] =
    ZIO.serviceWithZIO[DbContext[Dialect]] { ctx =>
      ctx.withConnection { conn =>
        val rendered = ctx.dialect.renderCreateTable(stmt)
        val ps = conn.prepareStatement(rendered.sql)
        try {
          ps.executeUpdate()
          ()
        } finally ps.close()
      }
    }

  /** 执行任意 DDL 语句 */
  def executeDDL(sql: String): ZIO[DbContext[Dialect], SQLException, Unit] =
    ZIO.serviceWithZIO[DbContext[Dialect]] { ctx =>
      ctx.withConnection { conn =>
        val stmt = conn.createStatement()
        try {
          stmt.execute(sql)
          ()
        } finally stmt.close()
      }
    }

  // ========== 通用更新执行 ==========

  /** 执行任意更新语句，返回影响的行数 */
  def executeUpdateSQL(
    sql: String,
    params: List[SqlParam]
  ): ZIO[DbContext[Dialect], SQLException, Long] =
    ZIO.serviceWithZIO[DbContext[Dialect]] { ctx =>
      ctx.withConnection { conn =>
        executeUpdateInternal(conn, RenderedSQL(sql, params))
      }
    }

  private def executeUpdateInternal(
    conn: Connection,
    rendered: RenderedSQL
  ): Long = {
    val ps = conn.prepareStatement(rendered.sql)
    try {
      setParameters(ps, rendered.params)
      ps.executeUpdate().toLong
    } finally ps.close()
  }

  // ========== 参数设置 ==========

  private[sorm] def setParameters(ps: PreparedStatement, params: List[SqlParam]): Unit = {
    params.zipWithIndex.foreach { case (param, idx) =>
      val jdbcIdx = idx + 1
      setParameter(ps, jdbcIdx, param)
    }
  }

  /** 类型安全的参数设置 - 穷尽匹配所有 SqlParam 类型 */
  private def setParameter(ps: PreparedStatement, jdbcIdx: Int, param: SqlParam): Unit = param match {
    case IntP(v)            => ps.setInt(jdbcIdx, v)
    case LongP(v)           => ps.setLong(jdbcIdx, v)
    case ShortP(v)          => ps.setShort(jdbcIdx, v)
    case ByteP(v)           => ps.setByte(jdbcIdx, v)
    case FloatP(v)          => ps.setFloat(jdbcIdx, v)
    case DoubleP(v)         => ps.setDouble(jdbcIdx, v)
    case BooleanP(v)        => ps.setBoolean(jdbcIdx, v)
    case StringP(v)         => ps.setString(jdbcIdx, v)
    case BigDecimalP(v)     => ps.setBigDecimal(jdbcIdx, v)
    case LocalDateP(v)      => ps.setObject(jdbcIdx, v)
    case LocalTimeP(v)      => ps.setTime(jdbcIdx, java.sql.Time.valueOf(v.withNano(0)))  // 截断纳秒
    case LocalDateTimeP(v)  => ps.setObject(jdbcIdx, v)
    case TimestampP(v)      => ps.setTimestamp(jdbcIdx, v)
    case OffsetDateTimeP(v) => ps.setObject(jdbcIdx, v)
    case BytesP(v)          => ps.setBytes(jdbcIdx, v)
    case NullP              => ps.setNull(jdbcIdx, Types.NULL)
  }
}
