# SORM 重构计划

## 当前架构问题

### 问题 1: 聚合方法绕过了 Wrapper 模式

**位置**: `DSL.scala:88-109`

**现状**:
```scala
inline def count: ZIO[DbContext, SQLException, Long] =
  ${ QueryMacro.countImpl[T]('q) }
inline def sum[R](inline f: T => R): ZIO[DbContext, SQLException, BigDecimal] =
  ${ QueryMacro.sumImpl[T, R]('q, 'f) }
```

**问题**:
- 与 `filter`, `map` 等返回 `JooqQuery[T]` 的模式不一致
- 用户无法获取聚合查询的 `.sql`
- 违反"查询即对象"的核心设计理念

**建议方案**:
```scala
// 返回 JooqQuery 或新建 JooqAggregateQuery
inline def count: JooqQuery[Long] = ...
q.count.sql     // 可以获取 SQL
q.count.execute // 执行
```

---

### 问题 2: QueryMacro 和 ActionMacro 中重复的 Schema 读取逻辑

**位置**:
- `QueryMacro.scala:463-506`
- `ActionMacro.scala:564-597`

**现状**: 两个文件中各自实现了完全相同的 `readSchema` 方法，而 `SchemaReader.scala` 已存在但未被复用。

**问题**:
- 违反 DRY 原则
- 修改 schema 读取逻辑需要同步修改多处
- 增加维护成本

**建议方案**:
```scala
// SchemaReader.scala - 作为唯一入口
object SchemaReader {
  def readSchema[T: Type](using Quotes): FullTableSchema
  def tableName[T: Type](using Quotes): String
  def columnNames[T: Type](using Quotes): List[String]
}

// QueryMacro/ActionMacro - 统一使用 SchemaReader
import SchemaReader.readSchema
```

---

### 问题 3: Migrator 独立于 Query 体系 ✅ 已修复

**位置**: `Query.scala`, `schema/SchemaOps.scala`, `schema/Migrator.scala`

**原问题**:
```scala
// 用户需要同时配置两套 dialect
val query = Query.h2       // 查询用
val migrator = Migrator.h2 // 迁移用 - 重复配置
```

**已修复**: Migrator 已彻底重构：
- `Migrator` 类已删除
- 运行时逻辑移至内部 `SchemaOps` 对象
- 宏重命名为 `SchemaMacro`，直接接受 `SQLDialect`
- Query 直接调用 `SchemaOps` 和 `SchemaMacro`

**新架构**:
```
Query.migrate[T]
    ↓ inline macro
SchemaMacro.migrateImpl[T](dialect)
    ↓ 生成代码调用
SchemaOps.executeMigration(dialect, tableDef)
```

**新 API**:
```scala
val query = Query.h2

// 迁移 - 统一通过 Query 访问
query.migrate[User]            // 执行迁移
query.preview[User]            // 预览 DDL
query.createTableDDL[User]     // 获取 CREATE TABLE DDL
query.readTableSchema("users") // 读取当前表结构
query.executeDDL(ddls)         // 执行 DDL 语句
```

---

### 问题 4: JooqQuery 中的 tableName 和 whereCondition 耦合

**位置**: `JooqQuery.scala:15-21`

**现状**:
```scala
final class JooqQuery[T](
  ...
  private[jooq] val tableName: String = "",
  private[jooq] val whereCondition: Option[DSLContext => Condition] = None
)
```

**问题**:
- `tableName` 和 `whereCondition` 是为支持 `update/delete` 而添加
- 污染了 SELECT 查询的纯粹性
- JooqQuery 承担了过多职责

**建议方案**:
```scala
// 方案 A: 引入 FilteredEntity 概念
class FilteredEntity[T](
  tableName: String,
  condition: Option[DSLContext => Condition],
  dialect: SQLDialect
) {
  inline def update(...): JooqAction[T]
  inline def delete: JooqAction[T]
}

// 方案 B: 保持现状但文档化
// 当前实现可工作，但需在设计文档中说明这是权衡后的选择
```

---

### 问题 5: GroupedQuery 缺乏与 JooqQuery 的统一抽象

**位置**: `GroupedQuery.scala`

**现状**: `GroupedQuery` 是独立的类，与 `JooqQuery` 没有共同的抽象。

**问题**:
- API 分裂，用户需要学习两套 API
- 无法复用通用逻辑

**建议方案**:
```scala
// 引入统一的 QueryLike trait
sealed trait QueryLike[T] {
  def dialect: SQLDialect
  def sql: String
}

class JooqQuery[T](...) extends QueryLike[List[T]]
class GroupedQuery[T, K](...) extends QueryLike[List[(K, T)]]
```

---

## 重构优先级

| 优先级 | 问题 | 理由 |
|--------|------|------|
| P0 | 问题 3 (Migrator 整合) | 用户体验影响最大 |
| P1 | 问题 2 (Schema 读取重复) | 违反 DRY，维护成本高 |
| P1 | 问题 1 (聚合方法) | 违反核心设计理念 |
| P2 | 问题 5 (GroupedQuery 统一) | 架构一致性 |
| P3 | 问题 4 (JooqQuery 耦合) | 当前可工作，优化项 |

---

## 重构进度

- [x] 问题 3: Migrator 整合到 Query 体系
- [ ] 问题 2: 统一 Schema 读取逻辑
- [ ] 问题 1: 统一聚合方法返回 Wrapper
- [ ] 问题 5: 引入 QueryLike 抽象
- [ ] 问题 4: 分离 JooqQuery 职责

---

## 已完成的重构

### Phase 1&2: DDL AST 重构 (2025-12-10)

**目标**: 将 SchemaDiff 的 DDL 生成从直接字符串拼接重构为基于 AST 的统一渲染

**完成内容**:

1. **扩展 AST Statement 类型**
   - 新增 `AlterTableStmt`, `CreateIndexStmt`, `DropIndexStmt`, `TruncateTableStmt`
   - 新增 `AlterTableOperation`: `AddColumnOp`, `DropColumnOp`, `AlterColumnOp`, `AddPrimaryKeyOp`, `DropPrimaryKeyOp`

2. **统一类型系统**
   - 为 `SqlType` 添加 `toDataType` 方法，实现到 AST `DataType` 的转换
   - 消除了 `sorm.schema.SqlType` 和 `sorm.ast.DataType` 之间的类型转换断层

3. **重构 SchemaDiff**
   - 所有操作（CreateTable, DropTable, AddColumn, DropColumn, AlterColumn, AddIndex, DropIndex, AddPrimaryKey, DropPrimaryKey）现在都实现 `toStatement: Statement`
   - `toSql(dialect)` 方法现在通过 `dialect.render(toStatement).sql` 实现，保持向后兼容

4. **Dialect DDL 渲染**
   - 各方言（H2, PostgreSQL, MySQL, SQLite）都实现了 `renderAlterTable`, `renderDropTable`, `renderTruncateTable`, `renderCreateIndex`, `renderDropIndex`
   - 正确处理方言差异（如 MySQL 的 backtick、SQLite 不支持 ALTER COLUMN 等）

5. **修复问题**
   - 修复了 `SchemaDiff.compare` 在表不存在时未生成索引创建语句的问题
   - 修复了 `SchemaOps.readTableSchema` 在 H2 中无法读取索引的大小写问题
   - 修复了索引名比较的大小写不敏感问题

6. **测试覆盖**
   - 新增 DDL 操作（ALTER TABLE, DROP TABLE, TRUNCATE TABLE, CREATE INDEX, DROP INDEX）的全面测试
   - 覆盖所有四种方言的 DDL 渲染
   - 正确处理方言限制（如 SQLite 不支持 ALTER COLUMN）

**架构示意**:
```
SchemaDiff.toStatement → Statement (AST)
                            ↓
                    Dialect.render(stmt)
                            ↓
                    RenderedSQL(sql, params)
```
