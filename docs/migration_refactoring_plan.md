# Migration 重构计划：集成到 AST -> Dialect 架构

## 当前架构问题

### 问题 1: 类型系统重复

**现状**:
```scala
// schema/TableDef.scala - 独立的类型系统
sealed trait SqlType {
  def render(dialect: Dialect): String
}
object SqlType {
  case object Integer extends SqlType
  case object BigInt extends SqlType
  case class Varchar(length: Int) extends SqlType
  // ... 20+ 种类型
}

// ast/Statement.scala - 另一套类型系统
enum DataType:
  case Integer
  case BigInt
  case Varchar(length: Int)
  // ... 19 种类型
```

**问题**:
- 两套类型系统维护成本高
- 类型映射容易出错
- 违反 DRY 原则

### 问题 2: DDL 生成逻辑分散

**现状**:
```scala
// SqlType 中有 render 逻辑
case object Integer extends SqlType {
  def render(dialect: Dialect): String = dialect.name match {
    case "PostgreSQL" => "INTEGER"
    case _ => "INT"
  }
}

// SchemaDiff 中也有 DDL 生成逻辑
case class CreateTable(table: TableDef) extends SchemaDiff {
  def toSql(dialect: Dialect): String = {
    // 手工拼接 CREATE TABLE SQL
    // 包含大量方言特定逻辑
  }
}
```

**问题**:
- DDL 生成逻辑没有统一入口
- 不使用 AST 的渲染机制
- 方言特定逻辑分散在多处

### 问题 3: 缺少 DDL Statement 抽象

**现状**:
- AST 只有 `CreateTableStmt`
- 缺少 `AlterTableStmt`, `DropTableStmt`, `CreateIndexStmt` 等
- `SchemaDiff` 直接生成 SQL 字符串，绕过了 AST

**问题**:
- Migration 操作无法享受 AST 带来的好处（类型安全、可测试性）
- 无法复用 Dialect 的渲染逻辑
- 违反统一抽象原则

---

## 重构方案

### Phase 1: 扩展 AST 以支持完整的 DDL 操作

#### 1.1 添加 ALTER TABLE 语句

```scala
// ast/Statement.scala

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
case class AddConstraintOp(constraint: Constraint) extends AlterTableOp
case class DropConstraintOp(constraintName: String) extends AlterTableOp
```

#### 1.2 添加索引相关语句

```scala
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
```

#### 1.3 添加其他 DDL 语句

```scala
/** DROP TABLE 语句 */
case class DropTableStmt(
  table: String,
  ifExists: Boolean = false
) extends Statement

/** TRUNCATE TABLE 语句 */
case class TruncateTableStmt(
  table: String
) extends Statement
```

### Phase 2: 在 Dialect 中实现 DDL 渲染

#### 2.1 扩展 Dialect trait

```scala
// dialect/Dialect.scala

trait Dialect {
  // 现有方法
  def renderSelect(stmt: SelectStmt): RenderedSQL
  def renderInsert(stmt: InsertStmt): RenderedSQL
  def renderUpdate(stmt: UpdateStmt): RenderedSQL
  def renderDelete(stmt: DeleteStmt): RenderedSQL
  def renderCreateTable(stmt: CreateTableStmt): RenderedSQL

  // 新增 DDL 方法
  def renderAlterTable(stmt: AlterTableStmt): RenderedSQL
  def renderCreateIndex(stmt: CreateIndexStmt): RenderedSQL
  def renderDropIndex(stmt: DropIndexStmt): RenderedSQL
  def renderDropTable(stmt: DropTableStmt): RenderedSQL
  def renderTruncateTable(stmt: TruncateTableStmt): RenderedSQL

  // 统一入口
  override def render(stmt: Statement): RenderedSQL = stmt match {
    case s: SelectStmt      => renderSelect(s)
    case s: InsertStmt      => renderInsert(s)
    case s: UpdateStmt      => renderUpdate(s)
    case s: DeleteStmt      => renderDelete(s)
    case s: CreateTableStmt => renderCreateTable(s)
    case s: AlterTableStmt  => renderAlterTable(s)    // 新增
    case s: CreateIndexStmt => renderCreateIndex(s)   // 新增
    case s: DropIndexStmt   => renderDropIndex(s)     // 新增
    case s: DropTableStmt   => renderDropTable(s)     // 新增
    case s: TruncateTableStmt => renderTruncateTable(s) // 新增
  }
}
```

#### 2.2 实现 ALTER TABLE 渲染（示例：PostgreSQL）

```scala
// dialect/PostgresDialect.scala

override def renderAlterTable(stmt: AlterTableStmt): RenderedSQL = {
  val tableName = quoteIdentifier(stmt.table)

  stmt.operation match {
    case AddColumnOp(column) =>
      val colDef = renderColumnDef(column)
      RenderedSQL.sql(s"ALTER TABLE $tableName ADD COLUMN $colDef")

    case DropColumnOp(colName) =>
      RenderedSQL.sql(s"ALTER TABLE $tableName DROP COLUMN ${quoteIdentifier(colName)}")

    case AlterColumnOp(column) =>
      // PostgreSQL 需要多条语句
      val colName = quoteIdentifier(column.name)
      val typeSql = s"ALTER TABLE $tableName ALTER COLUMN $colName TYPE ${renderDataType(column.dataType)}"
      val nullSql = if column.nullable then
        s"ALTER TABLE $tableName ALTER COLUMN $colName DROP NOT NULL"
      else
        s"ALTER TABLE $tableName ALTER COLUMN $colName SET NOT NULL"
      RenderedSQL.sql(s"$typeSql;\n$nullSql")

    case AddPrimaryKeyOp(columns) =>
      val cols = columns.map(quoteIdentifier).mkString(", ")
      RenderedSQL.sql(s"ALTER TABLE $tableName ADD PRIMARY KEY ($cols)")

    case DropPrimaryKeyOp() =>
      RenderedSQL.sql(s"ALTER TABLE $tableName DROP CONSTRAINT ${stmt.table}_pkey")
  }
}

private def renderColumnDef(column: ColumnDef): String = {
  val name = quoteIdentifier(column.name)
  val dataType = renderDataType(column.dataType)
  val nullable = if column.nullable then "" else " NOT NULL"
  val autoInc = if column.autoIncrement then "" else ""  // PostgreSQL uses SERIAL
  val default = column.defaultValue.map(v => s" DEFAULT ${renderExpr(v).sql}").getOrElse("")
  s"$name $dataType$nullable$autoInc$default"
}
```

#### 2.3 实现其他方言

对 H2、MySQL、SQLite 实现相同的方法，处理方言特定差异：

- **MySQL**: `ALTER TABLE ... MODIFY COLUMN` 语法
- **SQLite**: 有限的 ALTER TABLE 支持（需要重建表）
- **H2**: 类似 PostgreSQL 但有细微差异

### Phase 3: 统一类型系统

#### 3.1 移除 schema.SqlType

```scala
// 删除 schema/TableDef.scala 中的 SqlType 定义
// 使用 ast.DataType 替代
```

#### 3.2 建立 SqlType -> DataType 映射

```scala
// schema/TableDef.scala

/** 用于从数据库读取的临时类型表示 */
private[schema] object SqlTypeParser {
  /** 将数据库返回的类型字符串解析为 DataType */
  def parse(sqlTypeStr: String): DataType = {
    val normalized = sqlTypeStr.toUpperCase.trim
    normalized match {
      case "TINYINT" | "INT1" => DataType.SmallInt
      case "SMALLINT" | "INT2" => DataType.SmallInt
      case "INT" | "INTEGER" | "INT4" => DataType.Integer
      case "BIGINT" | "INT8" => DataType.BigInt
      case s if s.startsWith("VARCHAR") =>
        val len = extractLength(s).getOrElse(255)
        DataType.Varchar(len)
      case s if s.startsWith("DECIMAL") =>
        val (p, s) = extractPrecisionScale(s).getOrElse((10, 2))
        DataType.Decimal(p, s)
      // ... 其他类型
      case _ => DataType.Varchar(255)
    }
  }
}
```

#### 3.3 更新 ColumnDef

```scala
// schema/TableDef.scala

/** Schema 层的列定义（用于读取和比较） */
case class ColumnDef(
  name: String,
  dataType: DataType,  // 改为使用 ast.DataType
  nullable: Boolean,
  autoIncrement: Boolean = false,
  defaultValue: Option[ValueExpr] = None  // 改为使用 ast.ValueExpr
)
```

### Phase 4: 重构 SchemaDiff

#### 4.1 修改 SchemaDiff 返回 Statement

```scala
// schema/SchemaDiff.scala

sealed trait SchemaDiff {
  /** 转换为 AST Statement */
  def toStatement: Statement
}

object SchemaDiff {

  case class CreateTable(table: TableDef) extends SchemaDiff {
    def toStatement: CreateTableStmt = {
      CreateTableStmt(
        table = table.name,
        columns = table.columns.map(colDefToAstColumnDef),
        primaryKey = table.primaryKey,
        ifNotExists = false
      )
    }
  }

  case class AddColumn(tableName: String, column: ColumnDef) extends SchemaDiff {
    def toStatement: AlterTableStmt =
      AlterTableStmt(tableName, AddColumnOp(colDefToAstColumnDef(column)))
  }

  case class AlterColumn(tableName: String, column: ColumnDef) extends SchemaDiff {
    def toStatement: AlterTableStmt =
      AlterTableStmt(tableName, AlterColumnOp(colDefToAstColumnDef(column)))
  }

  case class DropColumn(tableName: String, columnName: String) extends SchemaDiff {
    def toStatement: AlterTableStmt =
      AlterTableStmt(tableName, DropColumnOp(columnName))
  }

  case class AddIndex(tableName: String, index: IndexDef) extends SchemaDiff {
    def toStatement: CreateIndexStmt =
      CreateIndexStmt(
        name = index.name,
        table = tableName,
        columns = index.columns,
        unique = index.unique
      )
  }

  case class DropIndex(tableName: String, indexName: String) extends SchemaDiff {
    def toStatement: DropIndexStmt =
      DropIndexStmt(name = indexName, table = Some(tableName))
  }

  case class AddPrimaryKey(tableName: String, columns: List[String]) extends SchemaDiff {
    def toStatement: AlterTableStmt =
      AlterTableStmt(tableName, AddPrimaryKeyOp(columns))
  }

  case class DropPrimaryKey(tableName: String) extends SchemaDiff {
    def toStatement: AlterTableStmt =
      AlterTableStmt(tableName, DropPrimaryKeyOp())
  }

  case class DropTable(tableName: String) extends SchemaDiff {
    def toStatement: DropTableStmt =
      DropTableStmt(table = tableName, ifExists = false)
  }

  // 辅助方法
  private def colDefToAstColumnDef(col: ColumnDef): ast.ColumnDef = {
    ast.ColumnDef(
      name = col.name,
      dataType = col.dataType,
      nullable = col.nullable,
      autoIncrement = col.autoIncrement,
      defaultValue = col.defaultValue
    )
  }

  // compare 方法保持不变
  def compare(expected: TableDef, actual: Option[TableDef]): List[SchemaDiff] = {
    // ... 现有逻辑不变
  }
}
```

#### 4.2 更新 SchemaOps 使用新架构

```scala
// schema/SchemaOps.scala

def executeMigration(dialect: Dialect, expected: TableDef): ZIO[DataSource, SQLException, MigrationResult] = {
  for {
    actual <- readTableSchema(dialect, expected.name)
    diffs = SchemaDiff.compare(expected, actual)

    // 使用 AST 和 Dialect 生成 SQL
    ddls = diffs.map { diff =>
      val stmt = diff.toStatement
      dialect.render(stmt).sql  // 统一使用 Dialect 渲染
    }

    result <- if ddls.isEmpty then
      ZIO.succeed(MigrationResult(expected.name, diffs, ddls, true))
    else
      executeDDL(ddls).as(MigrationResult(expected.name, diffs, ddls, true))
        .catchAll { e =>
          ZIO.succeed(MigrationResult(expected.name, diffs, ddls, false, Some(e.getMessage)))
        }
  } yield result
}
```

---

## 重构收益

### 1. 统一抽象
✅ 所有 SQL 生成都通过 AST -> Dialect 路径
✅ Migration 和 Query 使用相同的架构

### 2. 类型安全
✅ 编译时类型检查
✅ 消除类型系统重复

### 3. 可测试性
✅ 可以独立测试 SchemaDiff.toStatement
✅ 可以测试 Dialect.renderAlterTable 等方法
✅ 测试覆盖更全面

### 4. 可维护性
✅ DDL 渲染逻辑集中在 Dialect
✅ 新增方言只需实现 Dialect trait
✅ 修改 DDL 生成逻辑只需改一处

### 5. 可扩展性
✅ 容易添加新的 DDL 操作（如 RENAME, ADD CONSTRAINT）
✅ 容易支持新的数据库方言

---

## 实施步骤

### Step 1: 扩展 AST (不破坏现有代码)
- [ ] 在 `ast/Statement.scala` 中添加 DDL Statement
- [ ] 在 `ast/Expr.scala` 中添加必要的辅助类型

### Step 2: 在 Dialect 中实现渲染
- [ ] 在 `Dialect.scala` 中添加抽象方法
- [ ] 在 H2Dialect 中实现
- [ ] 在 PostgresDialect 中实现
- [ ] 在 MySQLDialect 中实现
- [ ] 在 SQLiteDialect 中实现

### Step 3: 编写 DDL 渲染测试
- [ ] 测试 ALTER TABLE 各种操作
- [ ] 测试 CREATE/DROP INDEX
- [ ] 测试 DROP TABLE
- [ ] 测试方言特定行为

### Step 4: 重构 schema 包
- [ ] 移除 `SqlType`，使用 `DataType`
- [ ] 更新 `ColumnDef` 使用 AST 类型
- [ ] 修改 `SchemaDiff.toStatement`
- [ ] 更新 `SchemaOps.executeMigration`

### Step 5: 更新测试
- [ ] 更新 MigrationSpec
- [ ] 确保所有测试通过

### Step 6: 文档和提交
- [ ] 更新重构文档
- [ ] 提交 commit

---

## 风险和注意事项

### 风险 1: SQLite 的 ALTER TABLE 限制
**问题**: SQLite 对 ALTER TABLE 的支持非常有限，只支持：
- ADD COLUMN
- RENAME COLUMN (3.25.0+)
- RENAME TABLE

其他操作（如 DROP COLUMN, ALTER COLUMN）需要重建表。

**解决方案**:
- 在 SQLiteDialect 中实现表重建逻辑
- 或在 SchemaDiff.compare 中为 SQLite 生成特殊的 diff

### 风险 2: 现有测试可能失败
**问题**: 类型系统变更可能导致测试失败

**解决方案**:
- 采用增量重构，每次只改一小部分
- 在每个步骤后运行测试

### 风险 3: 性能影响
**问题**: AST 构建可能有轻微性能开销

**解决方案**:
- Migration 是低频操作，性能影响可忽略
- 如有必要，可以缓存 Statement 对象

---

## 参考资料

- [AST 设计文档](./ast_design.md)
- [Dialect 实现指南](./dialect_implementation.md)
- [当前测试覆盖报告](./dialect_coverage.md)
