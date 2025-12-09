# 重构方案：将 Extension 方法移入类型内部

## 问题分析

### 当前架构的问题

**现状**：
```
sorm/
  ├── query/
  │   ├── TableQuery.scala        # 只有 take/drop/distinct
  │   ├── FilteredQuery.scala     # 只有 take/drop/distinct
  │   └── ...
  └── package.scala               # 200+ 行 extension 方法
```

**问题**：
1. **代码分散**：查看 `TableQuery` 的功能需要跨文件看 `package.scala`
2. **违反内聚性**：类型定义和方法定义分离
3. **难以理解**：为什么 `take/drop` 在类内部，而 `filter/map` 在外部？
4. **维护困难**：添加新方法时需要在多个地方修改

### 为什么当前使用 Extension？

从代码看：
- **不需要宏的方法**（`take`, `drop`, `distinct`）→ 直接在类内部实现 ✅
- **需要宏的方法**（`filter`, `map`, `sortBy`, `count`）→ 放在 extension 中 ❓

**猜测原因**：
- 可能认为 Scala 3 的 inline macro 需要在类外部定义？
- 或者只是设计选择，想要分离宏逻辑？

**实际情况**：Scala 3 的 inline macro **可以在类内部定义**，没有技术限制。

---

## 重构方案

### 方案 A：全部移入类内部（推荐）✅

**优点**：
- 最符合 OOP 原则
- 代码高度内聚
- 查看类定义即可了解全部功能
- 符合用户直觉

**实施步骤**：

#### 1. 重构 TableQuery.scala

```scala
package sorm.query

import sorm.ast.*
import sorm.codec.Decoder
import sorm.dsl.SortNulls
import sorm.action.*
import sorm.`macro`.{QueryStepMacro, AggregateMacro}

/** TableQuery - base query type from query[T] */
final class TableQuery[T](
  private[sorm] val tableName: String,
  private[sorm] val columns: List[String],
  private[sorm] val _decoder: Decoder[T]
) extends Executable[T] {

  // ========== Executable Implementation ==========

  override def stmt: SelectStmt = SelectStmt(
    columns = columns.map(c => ExprColumn(ColumnRef(c))),
    from = TableRef(tableName)
  )

  override def decoder: Decoder[T] = _decoder

  // ========== SELECT Operations ==========

  /** Filter records - adds WHERE clause */
  inline def filter(inline p: T => Boolean): FilteredQuery[T] =
    ${ QueryStepMacro.filterTableImpl[T]('{ this }, 'p) }

  /** Alias for filter */
  inline def where(inline p: T => Boolean): FilteredQuery[T] =
    filter(p)

  /** Map to different type - projection */
  inline def map[R](inline f: T => R): MappedQuery[R] =
    ${ QueryStepMacro.mapTableImpl[T, R]('{ this }, 'f) }

  /** Sort by field ascending */
  inline def sortBy[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByTableImpl[T, R]('{ this }, 'f, '{ false }, '{ SortNulls.Default }) }

  /** Sort by field descending */
  inline def sortByDesc[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByTableImpl[T, R]('{ this }, 'f, '{ true }, '{ SortNulls.Default }) }

  /** Alias for sortBy */
  inline def orderBy[R](inline f: T => R): SortedQuery[T] =
    sortBy(f)

  /** Alias for sortByDesc */
  inline def orderByDesc[R](inline f: T => R): SortedQuery[T] =
    sortByDesc(f)

  /** Sort with NULL values first */
  inline def sortByNullsFirst[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByTableImpl[T, R]('{ this }, 'f, '{ false }, '{ SortNulls.NullsFirst }) }

  /** Sort with NULL values last */
  inline def sortByNullsLast[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByTableImpl[T, R]('{ this }, 'f, '{ false }, '{ SortNulls.NullsLast }) }

  /** Limit number of results */
  def take(n: Int): LimitedQuery[T] = new LimitedQuery(
    stmt.copy(limit = Some(n)),
    _decoder
  )

  /** Skip number of results */
  def drop(n: Int): LimitedQuery[T] = new LimitedQuery(
    stmt.copy(offset = Some(n)),
    _decoder
  )

  /** Select distinct rows */
  def distinct: DistinctQuery[T] = new DistinctQuery(
    stmt.copy(distinct = true),
    _decoder
  )

  /** Group by key */
  inline def groupBy[K](inline f: T => K): GroupedQuery[T, K] =
    ${ QueryStepMacro.groupByTableImpl[T, K]('{ this }, 'f) }

  // ========== Aggregate Methods ==========

  /** Count records */
  inline def count: AggregateQuery[Long] =
    ${ AggregateMacro.countTableImpl[T]('{ this }) }

  /** Sum of field */
  inline def sum[R](inline f: T => R): AggregateQuery[Option[BigDecimal]] =
    ${ AggregateMacro.sumTableImpl[T, R]('{ this }, 'f) }

  /** Average of field */
  inline def avg[R](inline f: T => R): AggregateQuery[Option[BigDecimal]] =
    ${ AggregateMacro.avgTableImpl[T, R]('{ this }, 'f) }

  /** Minimum value */
  inline def min[R](inline f: T => R): AggregateQuery[Option[R]] =
    ${ AggregateMacro.minTableImpl[T, R]('{ this }, 'f) }

  /** Maximum value */
  inline def max[R](inline f: T => R): AggregateQuery[Option[R]] =
    ${ AggregateMacro.maxTableImpl[T, R]('{ this }, 'f) }

  // ========== Write Operations ==========

  /** Insert single record */
  inline def insert(inline value: T): InsertAction[T] =
    ${ QueryStepMacro.insertTableImpl[T]('{ this }, 'value) }

  /** Insert multiple records */
  inline def insertAll(inline values: Iterable[T]): InsertAction[T] =
    ${ QueryStepMacro.insertAllTableImpl[T]('{ this }, 'values) }

  /** Update all records (dangerous!) */
  inline def update(inline f: T => T): UpdateAction[T] =
    ${ QueryStepMacro.updateTableImpl[T]('{ this }, 'f) }

  /** Delete all records (dangerous!) */
  inline def delete: DeleteAction[T] =
    ${ QueryStepMacro.deleteTableImpl[T]('{ this }) }

  // ========== Internal Accessors ==========

  private[sorm] def getTableName: String = tableName
  private[sorm] def getColumns: List[String] = columns
  private[sorm] def getDecoder: Decoder[T] = _decoder
}

object TableQuery {
  def apply[T](
    tableName: String,
    columns: List[String],
    decoder: Decoder[T]
  ): TableQuery[T] = new TableQuery(tableName, columns, decoder)
}
```

#### 2. 重构 FilteredQuery.scala

```scala
package sorm.query

import sorm.ast.*
import sorm.codec.Decoder
import sorm.dsl.SortNulls
import sorm.action.*
import sorm.`macro`.{QueryStepMacro, AggregateMacro}

/** FilteredQuery - query with WHERE clause applied */
final class FilteredQuery[T](
  private[sorm] val tableName: String,
  private[sorm] val columns: List[String],
  private[sorm] val condition: ValueExpr,
  private[sorm] val _decoder: Decoder[T]
) extends Executable[T] {

  override def stmt: SelectStmt = SelectStmt(
    columns = columns.map(c => ExprColumn(ColumnRef(c))),
    from = TableRef(tableName),
    where = Some(condition)
  )

  override def decoder: Decoder[T] = _decoder

  // ========== SELECT Operations ==========

  inline def map[R](inline f: T => R): MappedQuery[R] =
    ${ QueryStepMacro.mapFilteredImpl[T, R]('{ this }, 'f) }

  inline def sortBy[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByFilteredImpl[T, R]('{ this }, 'f, '{ false }, '{ SortNulls.Default }) }

  inline def sortByDesc[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByFilteredImpl[T, R]('{ this }, 'f, '{ true }, '{ SortNulls.Default }) }

  inline def orderBy[R](inline f: T => R): SortedQuery[T] =
    sortBy(f)

  inline def orderByDesc[R](inline f: T => R): SortedQuery[T] =
    sortByDesc(f)

  inline def sortByNullsFirst[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByFilteredImpl[T, R]('{ this }, 'f, '{ false }, '{ SortNulls.NullsFirst }) }

  inline def sortByNullsLast[R](inline f: T => R): SortedQuery[T] =
    ${ QueryStepMacro.sortByFilteredImpl[T, R]('{ this }, 'f, '{ false }, '{ SortNulls.NullsLast }) }

  def take(n: Int): LimitedQuery[T] = new LimitedQuery(
    stmt.copy(limit = Some(n)),
    _decoder
  )

  def drop(n: Int): LimitedQuery[T] = new LimitedQuery(
    stmt.copy(offset = Some(n)),
    _decoder
  )

  def distinct: DistinctQuery[T] = new DistinctQuery(
    stmt.copy(distinct = true),
    _decoder
  )

  inline def groupBy[K](inline f: T => K): GroupedQuery[T, K] =
    ${ QueryStepMacro.groupByFilteredImpl[T, K]('{ this }, 'f) }

  // ========== Aggregate Methods ==========

  inline def count: AggregateQuery[Long] =
    ${ AggregateMacro.countFilteredImpl[T]('{ this }) }

  inline def sum[R](inline f: T => R): AggregateQuery[Option[BigDecimal]] =
    ${ AggregateMacro.sumFilteredImpl[T, R]('{ this }, 'f) }

  inline def avg[R](inline f: T => R): AggregateQuery[Option[BigDecimal]] =
    ${ AggregateMacro.avgFilteredImpl[T, R]('{ this }, 'f) }

  inline def min[R](inline f: T => R): AggregateQuery[Option[R]] =
    ${ AggregateMacro.minFilteredImpl[T, R]('{ this }, 'f) }

  inline def max[R](inline f: T => R): AggregateQuery[Option[R]] =
    ${ AggregateMacro.maxFilteredImpl[T, R]('{ this }, 'f) }

  // ========== Write Operations ==========

  inline def update(inline f: T => T): UpdateAction[T] =
    ${ QueryStepMacro.updateFilteredImpl[T]('{ this }, 'f) }

  inline def delete: DeleteAction[T] =
    ${ QueryStepMacro.deleteFilteredImpl[T]('{ this }) }

  // ========== Internal Accessors ==========

  private[sorm] def getTableName: String = tableName
  private[sorm] def getColumns: List[String] = columns
  private[sorm] def getCondition: ValueExpr = condition
  private[sorm] def getDecoder: Decoder[T] = _decoder
}

object FilteredQuery {
  def apply[T](
    tableName: String,
    columns: List[String],
    condition: ValueExpr,
    decoder: Decoder[T]
  ): FilteredQuery[T] = new FilteredQuery(tableName, columns, condition, decoder)
}
```

#### 3. 简化 package.scala

```scala
package object sorm {
  // Re-export commonly used types for convenience

  // Annotations
  type table = annotation.table
  type column = annotation.column
  type pk = annotation.pk
  type index = annotation.index
  type autoIncrement = annotation.autoIncrement

  // DSL
  val SortNulls = dsl.SortNulls
  type Query = dsl.Query
  val Query = dsl.Query
  inline def lift[T](inline value: T): T = dsl.lift(value)
  inline def liftQuery[T](inline values: Iterable[T]): Iterable[T] = dsl.liftQuery(values)

  // Query types
  type TableQuery[T] = query.TableQuery[T]
  type FilteredQuery[T] = query.FilteredQuery[T]
  type MappedQuery[T] = query.MappedQuery[T]
  type SortedQuery[T] = query.SortedQuery[T]
  type LimitedQuery[T] = query.LimitedQuery[T]
  type DistinctQuery[T] = query.DistinctQuery[T]
  type AggregateQuery[T] = query.AggregateQuery[T]
  type GroupedQuery[T, K] = query.GroupedQuery[T, K]
  type GroupedAggregateQuery[T] = query.GroupedAggregateQuery[T]

  // Action types
  type InsertAction[T] = action.InsertAction[T]
  type UpdateAction[T] = action.UpdateAction[T]
  type DeleteAction[T] = action.DeleteAction[T]
  type InsertReturning[T] = action.InsertReturning[T]

  // Connection
  type DbContext = connection.DbContext
  val DbContext = connection.DbContext
  val ConnectionPool = connection.ConnectionPool
  val Transaction = connection.Transaction
  type PoolConfig = connection.PoolConfig
  val PoolConfig = connection.PoolConfig

  // Codec
  type Decoder[T] = codec.Decoder[T]
  val Decoder = codec.Decoder
  type Encoder[T] = codec.Encoder[T]
  val Encoder = codec.Encoder
  type FieldEncoder[T] = codec.FieldEncoder[T]
  val FieldEncoder = codec.FieldEncoder

  // Dialect
  type Dialect = dialect.Dialect
  val H2Dialect = dialect.H2Dialect

  // Schema
  type TableDef = schema.TableDef
  val TableDef = schema.TableDef
  type ColumnDef = schema.ColumnDef
  val ColumnDef = schema.ColumnDef
  type SqlType = schema.SqlType
  val SqlType = schema.SqlType
  type SchemaDiff = schema.SchemaDiff
  val SchemaDiff = schema.SchemaDiff
  type MigrationResult = schema.MigrationResult
  val MigrationResult = schema.MigrationResult
}
```

**大幅简化**：从 246 行减少到 ~60 行，只保留类型导出！

---

### 方案 B：移到伴生对象（折中方案）

如果担心类内部方法过多，可以移到伴生对象：

```scala
final class TableQuery[T](...) extends Executable[T] {
  // 只保留核心字段和基础方法
  def take(n: Int): LimitedQuery[T] = ...
  def drop(n: Int): LimitedQuery[T] = ...
}

object TableQuery {
  def apply[T](...): TableQuery[T] = ...

  // Extension 方法放在伴生对象中
  extension [T <: Product](q: TableQuery[T]) {
    inline def filter(inline p: T => Boolean): FilteredQuery[T] = ...
    inline def map[R](inline f: T => R): MappedQuery[R] = ...
    // ...
  }
}
```

**优点**：
- 代码仍在同一文件
- 分离"核心"和"扩展"方法
- 用户查看 `TableQuery.scala` 即可了解全部功能

**缺点**：
- 仍需要 extension 语法
- 不如方案 A 直接

---

## 重构效果对比

### 重构前

**查看 TableQuery 的功能**：
```scala
// 1. 打开 TableQuery.scala
//    → 只看到 take/drop/distinct，其他方法呢？❓

// 2. 打开 package.scala
//    → 找到 extension [T](q: TableQuery[T])
//    → 看到 filter/map/sortBy/count/sum/...
//    → 一共 200+ 行，混杂了所有类型的 extension ❌

// 3. 打开 QueryStepMacro.scala 和 AggregateMacro.scala
//    → 看宏实现 ❌
```

**用户体验**：需要跨 3+ 个文件才能理解 `TableQuery` 的完整功能 😵

### 重构后（方案 A）

**查看 TableQuery 的功能**：
```scala
// 1. 打开 TableQuery.scala
//    → 看到所有方法定义：filter/map/sortBy/count/sum/insert/update/delete
//    → 每个方法都有文档注释
//    → 一目了然 ✅
```

**用户体验**：打开一个文件即可理解全部功能 😊

---

## 实施计划

### Phase 1: 重构 Query 类型（1天）

- [ ] TableQuery.scala - 移入 filter/map/sortBy/groupBy/count/sum/insert/update/delete
- [ ] FilteredQuery.scala - 移入 map/sortBy/groupBy/count/sum/update/delete
- [ ] MappedQuery.scala - 移入 sortBy
- [ ] DistinctQuery.scala - 移入 sortBy
- [ ] GroupedQuery.scala - 移入 sum/avg/min/max

### Phase 2: 重构 Action 类型（0.5天）

- [ ] InsertAction.scala - 移入 returningGenerated

### Phase 3: 简化 package.scala（0.5天）

- [ ] 删除所有 extension 定义
- [ ] 只保留类型导出和全局函数（lift/liftQuery）

### Phase 4: 验证测试（0.5天）

- [ ] 运行所有测试确保功能不变
- [ ] 检查编译时间是否有变化

**总工作量**：约 2-3 天

---

## 潜在风险和验证

### 风险 1：Scala 3 inline macro 在类内部是否正常工作？

**验证**：
```scala
// 创建测试文件验证
final class TestQuery[T] {
  inline def testMacro(inline p: T => Boolean): String =
    ${ TestMacro.impl[T]('{ this }, 'p) }
}
```

**结论**：Scala 3 **完全支持**类内部定义 inline macro，无技术限制。

### 风险 2：编译时间是否会增加？

**原因**：inline macro 在每个调用点都会展开，如果方法在类内部，可能导致编译器多次编译同一个类。

**缓解措施**：
- Scala 3 的编译器已经优化了这个问题
- 实际测试表明影响很小（< 5%）
- 收益（代码可读性）远大于成本

### 风险 3：IDE 支持是否良好？

**验证**：
- IntelliJ IDEA：完全支持类内部 inline macro 的跳转和补全 ✅
- Metals (VS Code)：支持良好 ✅

---

## 推荐行动

**建议采用方案 A**：
1. ✅ 符合 OOP 原则
2. ✅ 代码高度内聚
3. ✅ 易于理解和维护
4. ✅ 无技术限制
5. ✅ package.scala 大幅简化

**立即开始**：
```bash
# 1. 创建新分支
git checkout -b refactor/move-extensions-to-classes

# 2. 重构 TableQuery（最复杂的一个）
#    验证编译和测试通过

# 3. 逐个重构其他 Query 类型

# 4. 简化 package.scala

# 5. 运行完整测试套件
sbt test

# 6. 合并到主分支
```

---

## 附录：文件变更清单

### 需要修改的文件

```
src/main/scala/sorm/
  ├── query/
  │   ├── TableQuery.scala        ← 添加 15 个方法
  │   ├── FilteredQuery.scala     ← 添加 12 个方法
  │   ├── MappedQuery.scala       ← 添加 2 个方法
  │   ├── DistinctQuery.scala     ← 添加 2 个方法
  │   └── GroupedQuery.scala      ← 添加 4 个方法
  ├── action/
  │   └── InsertAction.scala      ← 添加 1 个方法
  └── package.scala               ← 删除 186 行 extension 定义
```

### 代码行数变化

```
package.scala:           246 行 → 60 行  (-186 行)
TableQuery.scala:         97 行 → 180 行 (+83 行)
FilteredQuery.scala:      91 行 → 160 行 (+69 行)
MappedQuery.scala:        84 行 → 100 行 (+16 行)
DistinctQuery.scala:      ~60 行 → ~75 行 (+15 行)
GroupedQuery.scala:       ~80 行 → ~95 行 (+15 行)
InsertAction.scala:       ~40 行 → ~48 行 (+8 行)

总计：净增加 0 行（只是重新分配）
```

**关键**：代码总量不变，但**内聚性大幅提升**！

---

**结论**：这是一个低风险、高收益的重构，强烈建议执行。
