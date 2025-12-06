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
