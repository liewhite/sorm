# Sorm 代码审查报告 - 2025-12-10

**审查范围**: DSL层、AST层、方言层的架构对应关系
**审查重点**:
1. 三层架构是否对应
2. 是否存在绕过架构的特殊代码
3. AST层是否可以省去

---

## 🔴 Critical Issues (必须立即修复)

### Issue #1: Schema模块严重违反架构设计 ⚠️

**问题位置**:
- `src/main/scala/sorm/schema/SchemaDiff.scala:17-27, 61-67, 79-92, 105-110, 121-126`
- `src/main/scala/sorm/schema/TableDef.scala:47-116`
- `src/main/scala/sorm/schema/SchemaOps.scala:28-31`

**问题描述**:

Schema模块完全**绕过了AST层和方言层**，直接在业务逻辑中通过字符串匹配 `dialect.name` 来生成不同的SQL：

```scala
// SchemaDiff.scala:17-19 - 特殊处理PostgreSQL的AUTO_INCREMENT
val autoIncStr = if col.autoIncrement then dialect.name match {
  case "PostgreSQL" => ""  // Use SERIAL type instead
  case _ => " AUTO_INCREMENT"
} else ""

// SchemaDiff.scala:79-92 - ALTER COLUMN的方言分发
def toSql(dialect: Dialect): String = dialect.name match {
  case "PostgreSQL" =>
    s"""ALTER TABLE ... ALTER COLUMN ... TYPE ...;
       |ALTER TABLE ... ALTER COLUMN ... $nullStr""".stripMargin
  case "MySQL" =>
    s"ALTER TABLE ... MODIFY COLUMN ..."
  case _ =>
    s"ALTER TABLE ... ALTER COLUMN ..."
}

// TableDef.scala:47-75 - SqlType.render的方言分发
case object Integer extends SqlType {
  def render(dialect: Dialect): String = dialect.name match {
    case "PostgreSQL" => "INTEGER"
    case _ => "INT"
  }
}
```

**架构违反分析**:

1. **虚假的抽象** (用户全局规范禁止):
   - 这是典型的"将代码集中起来然后通过if来分发"的反模式
   - 真正的抽象应该是减少冗余代码，提取共同逻辑，而不是用match分发

2. **绕过方言层**:
   - 这些SQL生成逻辑应该由各个Dialect实现
   - 而不是在SchemaDiff中通过字符串匹配 `dialect.name`

3. **绕过AST层**:
   - Schema的DDL操作没有使用AST中的 `CreateTableStmt`
   - 直接拼接SQL字符串，失去了AST的类型安全保障

4. **不可扩展**:
   - 每增加一个新数据库，都需要修改SchemaDiff和SqlType的多处match分支
   - 容易遗漏，容易出错

**对比：正确的架构实现** (Query/Action模块):

```scala
// ✅ Query模块的正确实现
TableQuery.stmt → SelectStmt (AST)
                  ↓
Dialect.renderSelect(stmt) → "SELECT ..." (MySQL)
                           → "SELECT ..." (PostgreSQL)
```

**推荐的修复方案**:

**方案A (推荐)**: 将DDL操作纳入AST层

```scala
// 1. 在 ast/Statement.scala 中添加DDL语句
case class AlterTableStmt(
  table: String,
  operation: AlterOperation
) extends Statement

sealed trait AlterOperation
case class AddColumnOp(column: ColumnDef) extends AlterOperation
case class AlterColumnOp(column: ColumnDef) extends AlterOperation
case class DropColumnOp(columnName: String) extends AlterOperation

// 2. 每个方言实现自己的DDL渲染
trait Dialect {
  def renderAlterTable(stmt: AlterTableStmt): RenderedSQL
}

// 3. PostgreSQL实现
object PostgresDialect extends Dialect {
  def renderAlterTable(stmt: AlterTableStmt): RenderedSQL = stmt.operation match {
    case AlterColumnOp(col) =>
      RenderedSQL.sql(s"""
        ALTER TABLE ${quoteIdentifier(stmt.table)}
        ALTER COLUMN ${quoteIdentifier(col.name)}
        TYPE ${renderDataType(col.dataType)}
      """)
    // ...
  }
}

// 4. MySQL实现
object MySQLDialect extends Dialect {
  def renderAlterTable(stmt: AlterTableStmt): RenderedSQL = stmt.operation match {
    case AlterColumnOp(col) =>
      RenderedSQL.sql(s"""
        ALTER TABLE ${quoteIdentifier(stmt.table)}
        MODIFY COLUMN ${quoteIdentifier(col.name)}
        ${renderDataType(col.dataType)}
      """)
    // ...
  }
}
```

**方案B**: 如果DDL不适合AST，至少将SQL生成逻辑移到Dialect

```scala
trait Dialect {
  // 将SQL生成逻辑移到方言层
  def renderAutoIncrement(col: ColumnDef): String
  def renderAlterColumn(table: String, col: ColumnDef): String
  def renderDropIndex(table: String, index: String): String
}

// SchemaDiff使用方言提供的方法
case class AlterColumn(tableName: String, column: ColumnDef) extends SchemaDiff {
  def toSql(dialect: Dialect): String =
    dialect.renderAlterColumn(tableName, column)  // 不再match
}
```

**修复后的好处**:
- ✅ 恢复三层架构的清晰边界
- ✅ 新增数据库只需实现Dialect trait，不需要修改业务逻辑
- ✅ Schema模块与Query/Action模块保持一致的架构
- ✅ 符合开闭原则：对扩展开放，对修改关闭

---

## 🟡 High Priority Issues

### Issue #2: 方言层的运行时异常检查应该前置

**问题位置**:
- `H2Dialect.scala:85-88`
- `PostgresDialect.scala:122-125`
- `MySQLDialect.scala:111-114, 118-120, 153-154, 177-178, 242-244`
- `SQLiteDialect.scala:67-68, 131-134, 266-268`

**问题描述**:

方言在 `renderInsert/renderUpdate/renderDelete` 等方法中抛出 `UnsupportedOperationException`：

```scala
// H2Dialect.scala:85-88
if stmt.upsert.isDefined then
  throw new UnsupportedOperationException(
    "H2 does not support ON CONFLICT/ON DUPLICATE KEY UPDATE. Use MERGE syntax instead."
  )

// MySQLDialect.scala:242-244
case BinaryOperator.ILike =>
  throw new UnsupportedOperationException(
    "MySQL does not support ILIKE. Use LOWER() with LIKE instead."
  )
```

**架构问题**:

1. **冗余的防御代码**:
   - `Dialect.canExecute` 方法已经通过 `Feature` 机制检查支持性
   - `InsertStmt.requiredFeatures` 已经正确声明了UPSERT需要的Feature
   - 这些运行时检查是多余的

2. **检查时机不当**:
   - 如果需要运行时检查，应该在执行前统一检查
   - 而不是在render阶段才抛出异常

3. **错误处理不一致**:
   - 有些特性通过Feature检查（Returning, LimitOffset）
   - 有些特性通过运行时异常检查（ILike, UPSERT）

**修复建议**:

```scala
// 方案1: 信任Feature机制，移除运行时检查
object H2Dialect extends Dialect {
  val supportedFeatures: Set[Feature] = Set(
    Feature.Returning,
    Feature.LimitOffset,
    Feature.AutoIncrement
    // 注意：不包含 OnConflictDoUpdate/OnConflictDoNothing
  )

  override def renderInsert(stmt: InsertStmt): RenderedSQL = {
    // 移除if stmt.upsert.isDefined的检查
    // 信任canExecute已经检查过了
  }
}

// 方案2: 添加Feature，统一检查
enum Feature:
  case ILike
  case OnConflictDoUpdate
  // ...

// 方案3: 改为断言，表明这是程序错误
override def renderInsert(stmt: InsertStmt): RenderedSQL = {
  assert(stmt.upsert.isEmpty, "H2 does not support UPSERT, should be caught by canExecute")
  // ...
}
```

---

### Issue #3: 方言特性不一致

**问题**: ILike和UPSERT特性的处理方式不统一

- ILike: 运行时异常，但Feature中没有对应声明
- UPSERT: 有Feature声明，但仍然有运行时异常检查

**修复建议**: 统一使用Feature机制

```scala
// ast/Feature.scala
enum Feature:
  // ...
  case ILike  // 添加ILike特性

// BinaryOp应该在AST生成阶段就避免生成ILike（如果不支持）
// 或者在canExecute阶段检查
```

---

## 🟢 Architectural Analysis

### Question: AST层是否可以省去？

**结论**: ❌ **不能省去，AST层提供了重要价值**

**AST层的价值**:

1. ✅ **类型安全的中间表示**:
   - AST确保了SQL结构的正确性
   - 编译时检查，而非运行时字符串拼接

2. ✅ **方言无关**:
   - 同一个AST可以被不同方言渲染成不同SQL
   - DSL层不需要关心底层数据库差异

3. ✅ **可测试性**:
   - 可以测试DSL→AST的转换，不需要实际数据库连接
   - 可以测试AST→SQL的渲染，使用mock Dialect

4. ✅ **可组合性**:
   - AST节点可以嵌套组合（子查询、CASE WHEN等）
   - 支持复杂SQL构造

5. ✅ **安全性**:
   - 参数化查询，防止SQL注入
   - SQL和参数分离存储（RenderedSQL）

**证据**:

```scala
// Executable.scala:14 - DSL通过.stmt获取AST
def stmt: SelectStmt

// TableQuery.scala:35-38 - 内部持有SelectStmt
override def stmt: SelectStmt = SelectStmt(
  columns = columns.map(c => ExprColumn(ColumnRef(c))),
  from = TableRef(tableName)
)

// Dialect.scala:27-33 - 方言统一渲染AST
def render(stmt: Statement): RenderedSQL = stmt match {
  case s: SelectStmt      => renderSelect(s)
  case s: InsertStmt      => renderInsert(s)
  case s: UpdateStmt      => renderUpdate(s)
  case s: DeleteStmt      => renderDelete(s)
  case s: CreateTableStmt => renderCreateTable(s)
}
```

**反例 - Schema模块绕过AST的问题**:

Schema模块直接生成SQL字符串，导致：
- ❌ 无法在编译时检查SQL正确性
- ❌ 每个方言都需要在SchemaDiff中重复实现逻辑（通过match分发）
- ❌ 代码中充斥着字符串拼接，容易出错
- ❌ 不符合开闭原则

**建议**: 保留AST层，并将Schema模块也纳入AST架构

---

## 📊 三层架构对应关系检查

### ✅ 正确的架构实现 (Query/Action模块)

**数据流**:
```
DSL (用户代码)
  query[User].filter(_.age > 18).sortBy(_.name)
       ↓ (宏展开)
Query Types
  TableQuery → FilteredQuery → SortedQuery
       ↓ (.stmt属性)
AST Layer
  SelectStmt(columns, from, where, orderBy)
       ↓ (dialect.render)
Dialect Layer
  H2Dialect.renderSelect(stmt) → RenderedSQL(sql, params)
       ↓ (QueryExecutor)
JDBC Execution
  PreparedStatement + parameter binding
```

**代码路径验证**:
- ✅ DSL → AST: `TableQuery.scala:35-38`, `FilteredQuery.scala:38-42`
- ✅ AST → SQL: `Dialect.scala:27-33`, `H2Dialect.scala:22-74`
- ✅ 无特殊分支: 所有查询操作都遵循统一的流程

**优点**:
- 清晰的分层边界
- 每一层职责单一
- 易于测试和扩展

---

### ❌ 违反架构的实现 (Schema模块)

**数据流**:
```
Schema DSL
  Migrator.migrate(tableDef)
       ↓
SchemaDiff (业务逻辑层)
  CreateTable.toSql(dialect)  ← ⚠️ 这里直接生成SQL
       ↓ (dialect.name match)   ← ⚠️ 通过字符串匹配分发
SQL String
  "CREATE TABLE ... AUTO_INCREMENT" (MySQL)
  "CREATE TABLE ... SERIAL" (PostgreSQL)
```

**问题**:
- ❌ 跳过了AST层
- ❌ 在SchemaDiff中直接根据 `dialect.name` 字符串匹配生成SQL
- ❌ SqlType.render也使用了dialect.name匹配
- ❌ 违反开闭原则：每增加新数据库需要修改多处

---

## 📈 对应关系总结表

| 功能模块 | DSL → AST | AST → SQL | 是否有特殊代码 | 架构评分 |
|---------|-----------|-----------|---------------|----------|
| SELECT  | ✅ 完整对应 | ✅ 方言渲染 | ✅ 无特殊代码 | 🟢 优秀 |
| INSERT  | ✅ 完整对应 | ✅ 方言渲染 | ⚠️ 运行时检查冗余 | 🟡 良好 |
| UPDATE  | ✅ 完整对应 | ✅ 方言渲染 | ⚠️ 运行时检查冗余 | 🟡 良好 |
| DELETE  | ✅ 完整对应 | ✅ 方言渲染 | ⚠️ 运行时检查冗余 | 🟡 良好 |
| Aggregate | ✅ 完整对应 | ✅ 方言渲染 | ✅ 无特殊代码 | 🟢 优秀 |
| JOIN    | ✅ 完整对应 | ✅ 方言渲染 | ✅ 无特殊代码 | 🟢 优秀 |
| UPSERT  | ✅ AST支持 | ✅ 方言渲染 | ⚠️ 运行时检查冗余 | 🟡 良好 |
| DDL (Schema) | ❌ 无AST | ❌ 直接拼接 | 🔴 大量dialect.name match | 🔴 差 |

**总体评价**: Query/Action模块架构优秀，Schema模块需要重构

---

## 🎯 修复优先级和行动计划

### P0 - Critical (立即修复)

**1. 重构Schema模块架构**

**选项A**: 将DDL纳入AST层（推荐）
- 在 `ast/Statement.scala` 中添加 `AlterTableStmt`, `DropTableStmt`
- 在 `Dialect` trait 中添加 `renderAlterTable`, `renderDropTable`
- 移除 `SchemaDiff.toSql` 中的 `dialect.name match` 逻辑
- 移除 `SqlType.render` 中的 `dialect.name match` 逻辑

**选项B**: 将SQL生成逻辑移到Dialect（次选）
- 在 `Dialect` trait 中添加DDL相关方法
- `SchemaDiff.toSql` 委托给 `dialect.renderXxx` 方法
- 每个方言实现自己的DDL生成逻辑

**预期成果**:
- Schema模块与Query/Action模块架构一致
- 符合开闭原则，易于扩展新数据库
- 消除所有的 `dialect.name match` 特殊代码

---

### P1 - High Priority (高优先级)

**2. 统一Feature检查机制**

- 移除方言层的冗余运行时异常检查
- 信任 `Dialect.canExecute` 和 `Statement.requiredFeatures`
- 将必要的运行时检查改为 `assert`（表明程序错误）

**3. 添加ILike特性**

- 在 `Feature` 枚举中添加 `ILike`
- PostgreSQL和H2声明支持ILike
- MySQL和SQLite不声明支持
- 移除 `renderBinaryOperator` 中的运行时异常

---

### P2 - Medium Priority (中优先级)

**4. 完善Feature覆盖**

- 审查所有数据库差异，确保都有对应Feature
- 考虑添加：`FullTextSearch`, `JsonOperators`, `ArrayType` 等

**5. 添加Schema模块的架构文档**

- 说明Schema模块的设计决策
- 如果Schema模块有特殊性，需要文档化说明原因

---

## 📝 TODO项审查

根据用户全局规范"不留TODO，留TODO必须说明原因"：

✅ **符合规范的TODO**:

1. `Feature.scala:42` - "TODO: 实现后重新添加"
   - 说明：窗口函数、CTE、JSON操作符等功能未实现
   - 符合规范：有明确说明原因

2. `AggregateMacro.scala:237` - "TODO: Better approach is to track column names explicitly"
   - 说明：当前实现的技术债务，建议改进方向
   - 符合规范：有说明原因和改进建议

---

## 🏆 总体评价

| 维度 | 评分 | 说明 |
|-----|------|------|
| 架构清晰度 | 🟡 7/10 | Query/Action优秀，Schema偏离设计 |
| 代码质量 | 🟢 8/10 | 大部分类型安全、可读性好 |
| 可扩展性 | 🟡 6/10 | Schema模块扩展需修改多处 |
| 测试覆盖 | 🟢 8/10 | 188个测试，覆盖主要功能 |
| 文档完善性 | 🟢 9/10 | 架构文档清晰完整 |

**核心问题**: Schema模块严重偏离三层架构设计

**核心建议**: 优先重构Schema模块，将其纳入统一的架构设计中

---

## 🔍 附录：特殊代码统计

### dialect.name字符串匹配出现次数

```
SchemaDiff.scala:
  - Line 17: dialect.name match (AUTO_INCREMENT)
  - Line 23: dialect.name == "PostgreSQL" (SERIAL type)
  - Line 79: dialect.name match (ALTER COLUMN syntax)
  - Line 105: dialect.name match (DROP INDEX syntax)
  - Line 121: dialect.name match (DROP PRIMARY KEY syntax)

TableDef.scala:
  - Line 47-116: SqlType.render方法中多处dialect.name match
    - Integer: line 47
    - Float: line 58
    - Double: line 64
    - Boolean: line 72
    - Timestamp: line 99
    - TimestampWithTZ: line 106
    - Uuid: line 113
    - Blob: line 120

SchemaOps.scala:
  - Line 28: dialect.name match (schema pattern)

Total: 约15处dialect.name字符串匹配
```

**结论**: Schema模块中存在大量通过字符串匹配分发逻辑的特殊代码，严重违反架构设计原则。

---

**审查完成时间**: 2025-12-10
**审查人**: Claude Code
**下次审查建议**: Schema模块重构完成后
