package sorm.ast

/** SQL 语句 AST */
sealed trait Statement {
  /** 此语句需要的方言特性 */
  def requiredFeatures: Set[Feature] = Set.empty
}

// ========== SELECT ==========

/** SELECT 语句 */
case class SelectStmt(
  columns: List[SelectColumn],
  from: FromClause,
  where: Option[ValueExpr] = None,
  groupBy: List[ColumnRef] = Nil,
  having: Option[ValueExpr] = None,
  orderBy: List[OrderByClause] = Nil,
  limit: Option[Int] = None,
  offset: Option[Int] = None,
  distinct: Boolean = false
) extends Statement {
  override def requiredFeatures: Set[Feature] = {
    var features = Set.empty[Feature]
    if limit.isDefined || offset.isDefined then
      features += Feature.LimitOffset
    if orderBy.exists(_.nullsHandling != NullsHandling.Default) then
      features += Feature.NullsFirstLast
    features
  }
}

/** SELECT 列 */
sealed trait SelectColumn

/** 所有列 (*) */
case class AllColumns(table: Option[String] = None) extends SelectColumn

/** 表达式列 */
case class ExprColumn(
  expr: ValueExpr,
  alias: Option[String] = None
) extends SelectColumn

/** FROM 子句 */
sealed trait FromClause

/** 表引用 */
case class TableRef(
  name: String,
  alias: Option[String] = None
) extends FromClause

/** JOIN 子句 */
case class JoinClause(
  left: FromClause,
  right: FromClause,
  joinType: JoinType,
  on: ValueExpr
) extends FromClause

/** 子查询作为 FROM */
case class SubqueryFrom(
  query: SelectStmt,
  alias: String
) extends FromClause

/** JOIN 类型 */
enum JoinType:
  case Inner, Left, Right, Full, Cross

/** ORDER BY 子句 */
case class OrderByClause(
  expr: ValueExpr,
  direction: SortDirection = SortDirection.Asc,
  nullsHandling: NullsHandling = NullsHandling.Default
)

/** 排序方向 */
enum SortDirection:
  case Asc, Desc

/** NULL 值处理 */
enum NullsHandling:
  case Default, NullsFirst, NullsLast

// ========== INSERT ==========

/** INSERT 语句 */
case class InsertStmt(
  table: String,
  columns: List[String],
  values: List[List[ValueExpr]],
  returning: Option[List[String]] = None,
  upsert: Option[UpsertClause] = None
) extends Statement {
  override def requiredFeatures: Set[Feature] = {
    var features = Set.empty[Feature]
    if returning.isDefined then features += Feature.Returning

    upsert.foreach {
      case UpsertClause.OnConflict(_, ConflictAction.DoNothing) =>
        features += Feature.OnConflictDoNothing
      case UpsertClause.OnConflict(_, ConflictAction.DoUpdate(_)) =>
        features += Feature.OnConflictDoUpdate
      case UpsertClause.OnDuplicateKeyUpdate(_) =>
        features += Feature.OnDuplicateKeyUpdate
    }
    features
  }
}

/** UPSERT 子句 (不同数据库有不同语法) */
enum UpsertClause:
  /** PostgreSQL/SQLite: INSERT ... ON CONFLICT (columns) DO UPDATE/NOTHING */
  case OnConflict(conflictColumns: List[String], action: ConflictAction)

  /** MySQL: INSERT ... ON DUPLICATE KEY UPDATE */
  case OnDuplicateKeyUpdate(assignments: List[(String, ValueExpr)])

/** ON CONFLICT 的操作 */
enum ConflictAction:
  /** DO NOTHING: 冲突时忽略插入 */
  case DoNothing

  /** DO UPDATE SET ...: 冲突时更新 */
  case DoUpdate(assignments: List[(String, ValueExpr)])

// ========== UPDATE ==========

/** UPDATE 语句 */
case class UpdateStmt(
  table: String,
  assignments: List[(String, ValueExpr)],
  where: Option[ValueExpr] = None,
  returning: Option[List[String]] = None
) extends Statement {
  override def requiredFeatures: Set[Feature] =
    if returning.isDefined then Set(Feature.Returning) else Set.empty
}

// ========== DELETE ==========

/** DELETE 语句 */
case class DeleteStmt(
  table: String,
  where: Option[ValueExpr] = None,
  returning: Option[List[String]] = None
) extends Statement {
  override def requiredFeatures: Set[Feature] =
    if returning.isDefined then Set(Feature.Returning) else Set.empty
}

// ========== DDL ==========

/** CREATE TABLE 语句 */
case class CreateTableStmt(
  table: String,
  columns: List[ColumnDef],
  primaryKey: Option[List[String]] = None,
  ifNotExists: Boolean = false
) extends Statement

/** 列定义 */
case class ColumnDef(
  name: String,
  dataType: DataType,
  nullable: Boolean = true,
  autoIncrement: Boolean = false,
  defaultValue: Option[ValueExpr] = None
)

/** DROP TABLE 语句 */
case class DropTableStmt(
  table: String,
  ifExists: Boolean = false
) extends Statement

/** TRUNCATE TABLE 语句 */
case class TruncateTableStmt(
  table: String
) extends Statement

/** ALTER TABLE 语句 */
case class AlterTableStmt(
  table: String,
  operation: AlterTableOp
) extends Statement

/** ALTER TABLE 操作类型 */
sealed trait AlterTableOp

case class AddColumnOp(column: ColumnDef) extends AlterTableOp
case class DropColumnOp(columnName: String) extends AlterTableOp
case class AlterColumnOp(column: ColumnDef) extends AlterTableOp
case class AddPrimaryKeyOp(columns: List[String]) extends AlterTableOp
case class DropPrimaryKeyOp() extends AlterTableOp

/** CREATE INDEX 语句 */
case class CreateIndexStmt(
  name: String,
  table: String,
  columns: List[String],
  unique: Boolean = false,
  ifNotExists: Boolean = false
) extends Statement

/** DROP INDEX 语句 */
case class DropIndexStmt(
  name: String,
  table: Option[String] = None,  // MySQL 需要指定表名
  ifExists: Boolean = false
) extends Statement

// ========== 数据类型 ==========

/** SQL 数据类型 */
enum DataType:
  case Integer
  case BigInt
  case SmallInt
  case TinyInt       // Added for completeness
  case Decimal(precision: Int, scale: Int)
  case Real          // Also known as Float
  case DoublePrecision
  case Boolean
  case Varchar(length: Int)
  case Text
  case Date
  case Time
  case Timestamp
  case TimestampWithTimezone
  case Uuid
  case Bytea         // Also known as Blob
  case Json
  case Jsonb

object DataType:
  /** Parse SQL type string from database metadata */
  def parse(sqlTypeStr: String): DataType = {
    val normalized = sqlTypeStr.toUpperCase.trim
    normalized match {
      case "TINYINT" | "INT1" => TinyInt
      case "SMALLINT" | "INT2" => SmallInt
      case "INT" | "INTEGER" | "INT4" => Integer
      case "BIGINT" | "INT8" => BigInt
      case "FLOAT" | "REAL" | "FLOAT4" => Real
      case "DOUBLE" | "DOUBLE PRECISION" | "FLOAT8" => DoublePrecision
      case "BOOLEAN" | "BOOL" | "BIT" => Boolean
      case s if s.startsWith("VARCHAR") || s.startsWith("CHARACTER VARYING") =>
        val len = extractLength(s).getOrElse(255)
        Varchar(len)
      case "TEXT" | "CLOB" => Text
      case s if s.startsWith("DECIMAL") || s.startsWith("NUMERIC") =>
        val (p, sc) = extractPrecisionScale(s).getOrElse((10, 2))
        Decimal(p, sc)
      case "DATE" => Date
      case "TIME" => Time
      case s if s.contains("TIMESTAMP") && s.contains("WITH TIME ZONE") => TimestampWithTimezone
      case s if s.contains("TIMESTAMP") || s == "DATETIME" => Timestamp
      case "UUID" | "CHAR(36)" => Uuid
      case "BLOB" | "BYTEA" | "BINARY" => Bytea
      case "JSON" => Json
      case "JSONB" => Jsonb
      case unknown => throw new IllegalArgumentException(s"Unknown SQL type: '$unknown'")
    }
  }

  private def extractLength(s: String): Option[Int] = {
    val regex = """.*\((\d+)\).*""".r
    s match {
      case regex(len) => Some(len.toInt)
      case _ => None
    }
  }

  private def extractPrecisionScale(s: String): Option[(Int, Int)] = {
    val regex = """.*\((\d+)\s*,\s*(\d+)\).*""".r
    val regex2 = """.*\((\d+)\).*""".r
    s match {
      case regex(p, sc) => Some((p.toInt, sc.toInt))
      case regex2(p) => Some((p.toInt, 0))
      case _ => None
    }
  }
