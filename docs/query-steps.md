# Query Step 类型设计

## 1. SQL SELECT 语法结构

```sql
SELECT [DISTINCT] columns
FROM table
[WHERE condition]
[GROUP BY columns [HAVING condition]]
[ORDER BY columns [ASC|DESC] [NULLS FIRST|LAST]]
[LIMIT n]
[OFFSET n]
```

## 2. SQL 语法状态转换图

```
                              query[T]
                                 │
                                 ▼
                        ┌───────────────┐
                        │  TableQuery   │ ← 基础查询 (SELECT * FROM table)
                        │               │
                        │ 可以:          │
                        │ - filter      │
                        │ - map         │
                        │ - sortBy      │
                        │ - take/drop   │
                        │ - distinct    │
                        │ - groupBy     │
                        │ - insert      │
                        │ - execute     │
                        └───────┬───────┘
                                │
        ┌───────────────────────┼───────────────────────┬───────────────────┐
        │                       │                       │                   │
        ▼                       ▼                       ▼                   ▼
 ┌─────────────┐        ┌──────────────┐       ┌──────────────┐    ┌───────────────┐
 │ .filter()   │        │ .map()       │       │ .sortBy()    │    │ .groupBy()    │
 └──────┬──────┘        └──────┬───────┘       └──────┬───────┘    └───────┬───────┘
        │                      │                      │                    │
        ▼                      ▼                      ▼                    ▼
 ┌─────────────┐        ┌──────────────┐       ┌──────────────┐    ┌───────────────┐
 │FilteredQuery│        │ MappedQuery  │       │ SortedQuery  │    │ GroupedQuery  │
 │             │        │              │       │              │    │               │
 │ 可以:        │        │ 可以:         │       │ 可以:         │    │ 可以:          │
 │ - map       │        │ - sortBy     │       │ - take/drop  │    │ - count       │
 │ - sortBy    │        │ - take/drop  │       │ - execute    │    │ - sum/avg     │
 │ - take/drop │        │ - distinct   │       │              │    │ - min/max     │
 │ - distinct  │        │ - execute    │       │ 不能:         │    │ - execute     │
 │ - groupBy   │        │              │       │ - filter     │    │               │
 │ - update    │        │ 不能:         │       │ - map        │    │ 不能:          │
 │ - delete    │        │ - filter     │       │ - sortBy     │    │ - filter      │
 │ - execute   │        │ - update     │       │              │    │ - map         │
 │             │        │ - delete     │       │              │    │ - sortBy      │
 │ 不能:        │        │              │       │              │    │               │
 │ - insert    │        │              │       │              │    │               │
 └─────────────┘        └──────────────┘       └──────────────┘    └───────────────┘
```

## 3. Query Step 类型定义

### 3.1 类型层次

```scala
// ========== 核心 Trait ==========

/** 可执行查询 - 返回列表的查询类型 */
trait Executable[T] {
  def sql: String
  def sqlWithParams: String
  def execute: ZIO[DbContext, SQLException, List[T]]
  def executeSingle: ZIO[DbContext, SQLException, T]
  def executeOption: ZIO[DbContext, SQLException, Option[T]]
}

// ========== Query Step 类型 ==========

/** 基础表查询 - query[T] 的返回类型 */
class TableQuery[T]     extends Executable[T]

/** 过滤后的查询 - .filter() 的返回类型 */
class FilteredQuery[T]  extends Executable[T]

/** 投影后的查询 - .map() 的返回类型 */
class MappedQuery[R]    extends Executable[R]

/** 排序后的查询 - .sortBy() 的返回类型 */
class SortedQuery[T]    extends Executable[T]

/** 分页后的查询 - .take()/.drop() 的返回类型 */
class LimitedQuery[T]   extends Executable[T]

/** 分组查询 - .groupBy() 的返回类型 (只能做聚合) */
class GroupedQuery[T, K]

/** 聚合查询 - 聚合方法的返回类型 */
class AggregateQuery[R] {
  def sql: String
  def executeSingle: ZIO[DbContext, SQLException, R]  // 非分组
  def execute: ZIO[DbContext, SQLException, List[R]]  // 分组
}

// ========== Action 类型 ==========

/** 插入操作 */
class InsertAction[T] {
  def sql: String
  def execute: ZIO[DbContext, SQLException, Long]
  def returningGenerated[R](f: T => R): InsertReturning[R]
}

/** 带返回值的插入操作 */
class InsertReturning[R] {
  def sql: String
  def execute: ZIO[DbContext, SQLException, R]
}

/** 更新操作 */
class UpdateAction[T] {
  def sql: String
  def execute: ZIO[DbContext, SQLException, Long]
}

/** 删除操作 */
class DeleteAction[T] {
  def sql: String
  def execute: ZIO[DbContext, SQLException, Long]
}
```

### 3.2 方法可用性矩阵

| 方法 | TableQuery | FilteredQuery | MappedQuery | SortedQuery | GroupedQuery | AggregateQuery |
|------|:----------:|:-------------:|:-----------:|:-----------:|:------------:|:--------------:|
| `filter` / `where` | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| `map` | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| `sortBy` / `orderBy` | ✅ | ✅ | ✅ | ❌ | ❌ | ❌ |
| `take` / `limit` | ✅ | ✅ | ✅ | ✅ | ❌ | ❌ |
| `drop` / `offset` | ✅ | ✅ | ✅ | ✅ | ❌ | ❌ |
| `distinct` | ✅ | ✅ | ✅ | ❌ | ❌ | ❌ |
| `groupBy` | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| `count` | ✅ | ✅ | ❌ | ❌ | ✅ | ❌ |
| `sum` / `avg` / `min` / `max` | ✅ | ✅ | ❌ | ❌ | ✅ | ❌ |
| `insert` | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| `insertAll` | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| `update` | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| `delete` | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| `sql` | ✅ | ✅ | ✅ | ✅ | ❌ | ✅ |
| `execute` | ✅ | ✅ | ✅ | ✅ | ❌ | ✅ |

### 3.3 类型转换图

```
TableQuery[T]
    │
    ├── .filter(p)        → FilteredQuery[T]
    ├── .map(f)           → MappedQuery[R]
    ├── .sortBy(f)        → SortedQuery[T]
    ├── .take(n)          → LimitedQuery[T]
    ├── .distinct         → DistinctQuery[T]
    ├── .groupBy(f)       → GroupedQuery[T, K]
    ├── .insert(v)        → InsertAction[T]
    ├── .insertAll(vs)    → InsertAction[T]
    ├── .update(f)        → UpdateAction[T]     // 更新全表
    └── .delete           → DeleteAction[T]     // 删除全表

FilteredQuery[T]
    │
    ├── .map(f)           → MappedQuery[R]
    ├── .sortBy(f)        → SortedQuery[T]
    ├── .take(n)          → LimitedQuery[T]
    ├── .distinct         → DistinctQuery[T]
    ├── .groupBy(f)       → GroupedQuery[T, K]
    ├── .update(f)        → UpdateAction[T]     // 条件更新
    └── .delete           → DeleteAction[T]     // 条件删除

MappedQuery[R]
    │
    ├── .sortBy(f)        → SortedQuery[R]
    ├── .take(n)          → LimitedQuery[R]
    └── .distinct         → DistinctQuery[R]

SortedQuery[T]
    │
    ├── .take(n)          → LimitedQuery[T]
    └── .drop(n)          → LimitedQuery[T]

GroupedQuery[T, K]
    │
    ├── .count            → AggregateQuery[(K, Long)]
    ├── .sum(f)           → AggregateQuery[(K, BigDecimal)]
    ├── .avg(f)           → AggregateQuery[(K, BigDecimal)]
    ├── .min(f)           → AggregateQuery[(K, R)]
    └── .max(f)           → AggregateQuery[(K, R)]

AggregateQuery[R]
    │
    ├── .sql              → String
    └── .execute          → ZIO[DbContext, SQLException, List[R]]
```

## 4. 详细类型设计

### 4.1 TableQuery[T] - 基础表查询

```scala
/** 基础表查询 - query[T] 的返回类型
  *
  * 这是最基础的查询类型，支持所有操作
  */
final class TableQuery[T](
  private[jooq] val tableName: String,
  private[jooq] val columns: List[String],
  private[jooq] val decoder: Decoder[T],
  private[jooq] val dialect: SQLDialect
) extends Executable[T] {

  // SELECT 操作
  def filter(p: T => Boolean): FilteredQuery[T]
  def map[R](f: T => R): MappedQuery[R]
  def sortBy[R](f: T => R): SortedQuery[T]
  def take(n: Int): LimitedQuery[T]
  def drop(n: Int): LimitedQuery[T]
  def distinct: DistinctQuery[T]
  def groupBy[K](f: T => K): GroupedQuery[T, K]

  // 聚合 - 返回 AggregateQuery，统一 .sql / .execute 模式
  def count: AggregateQuery[Long]
  def sum[R](f: T => R): AggregateQuery[BigDecimal]
  def avg[R](f: T => R): AggregateQuery[BigDecimal]
  def min[R](f: T => R): AggregateQuery[R]
  def max[R](f: T => R): AggregateQuery[R]

  // 写操作
  def insert(value: T): InsertAction[T]
  def insertAll(values: Iterable[T]): InsertAction[T]
  def update(f: T => T): UpdateAction[T]  // 全表更新 (危险)
  def delete: DeleteAction[T]              // 全表删除 (危险)

  // 执行
  def sql: String
  def execute: ZIO[DbContext, SQLException, List[T]]
}
```

### 4.2 FilteredQuery[T] - 过滤后的查询

```scala
/** 过滤后的查询 - .filter() 的返回类型
  *
  * 已有 WHERE 条件，支持继续构建或写操作
  */
final class FilteredQuery[T](
  private[jooq] val tableName: String,
  private[jooq] val columns: List[String],
  private[jooq] val condition: DSLContext => Condition,
  private[jooq] val decoder: Decoder[T],
  private[jooq] val dialect: SQLDialect
) extends Executable[T] {

  // 不能再 filter (已有条件)
  // 不能 insert (已过滤)

  // SELECT 操作
  def map[R](f: T => R): MappedQuery[R]
  def sortBy[R](f: T => R): SortedQuery[T]
  def take(n: Int): LimitedQuery[T]
  def drop(n: Int): LimitedQuery[T]
  def distinct: DistinctQuery[T]
  def groupBy[K](f: T => K): GroupedQuery[T, K]

  // 聚合 - 返回 AggregateQuery
  def count: AggregateQuery[Long]
  def sum[R](f: T => R): AggregateQuery[BigDecimal]
  def avg[R](f: T => R): AggregateQuery[BigDecimal]
  def min[R](f: T => R): AggregateQuery[R]
  def max[R](f: T => R): AggregateQuery[R]

  // 写操作 (带条件)
  def update(f: T => T): UpdateAction[T]
  def delete: DeleteAction[T]

  // 执行
  def sql: String
  def execute: ZIO[DbContext, SQLException, List[T]]
}
```

### 4.3 MappedQuery[R] - 投影后的查询

```scala
/** 投影后的查询 - .map() 的返回类型
  *
  * 已指定 SELECT 列，不能再 filter/update/delete
  */
final class MappedQuery[R](
  private[jooq] val queryBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[R],
  private[jooq] val dialect: SQLDialect
) extends Executable[R] {

  // 不能 filter (列已变)
  // 不能 map (已投影)
  // 不能 update/delete (列已变)

  // SELECT 操作
  def sortBy[S](f: R => S): SortedQuery[R]
  def take(n: Int): LimitedQuery[R]
  def drop(n: Int): LimitedQuery[R]
  def distinct: DistinctQuery[R]

  // 执行
  def sql: String
  def execute: ZIO[DbContext, SQLException, List[R]]
}
```

### 4.4 SortedQuery[T] - 排序后的查询

```scala
/** 排序后的查询 - .sortBy() 的返回类型
  *
  * 已有 ORDER BY，只能分页或执行
  */
final class SortedQuery[T](
  private[jooq] val queryBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[T],
  private[jooq] val dialect: SQLDialect
) extends Executable[T] {

  // 不能 filter/map/sortBy

  // 分页
  def take(n: Int): LimitedQuery[T]
  def drop(n: Int): LimitedQuery[T]

  // 执行
  def sql: String
  def execute: ZIO[DbContext, SQLException, List[T]]
}
```

### 4.5 LimitedQuery[T] - 分页后的查询

```scala
/** 分页后的查询 - .take()/.drop() 的返回类型
  *
  * 已有 LIMIT/OFFSET，只能执行
  */
final class LimitedQuery[T](
  private[jooq] val queryBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[T],
  private[jooq] val dialect: SQLDialect
) extends Executable[T] {

  // 基本只能执行
  // 可以继续 take/drop 来覆盖
  def take(n: Int): LimitedQuery[T]
  def drop(n: Int): LimitedQuery[T]

  // 执行
  def sql: String
  def execute: ZIO[DbContext, SQLException, List[T]]
}
```

### 4.6 GroupedQuery[T, K] - 分组查询

```scala
/** 分组查询 - .groupBy() 的返回类型
  *
  * 已有 GROUP BY，通过聚合方法转换为 AggregateQuery
  */
final class GroupedQuery[T, K](
  private[jooq] val tableName: String,
  private[jooq] val groupField: String,
  private[jooq] val condition: Option[DSLContext => Condition],
  private[jooq] val keyDecoder: Decoder[K],
  private[jooq] val dialect: SQLDialect
) {
  // 聚合方法 - 返回 AggregateQuery，可以 .sql / .execute
  def count: AggregateQuery[(K, Long)]
  def sum[R](f: T => R): AggregateQuery[(K, BigDecimal)]
  def avg[R](f: T => R): AggregateQuery[(K, BigDecimal)]
  def min[R](f: T => R): AggregateQuery[(K, R)]
  def max[R](f: T => R): AggregateQuery[(K, R)]
}
```

### 4.7 AggregateQuery[R] - 聚合查询结果

```scala
/** 聚合查询 - 聚合方法的返回类型
  *
  * 可以 .sql 查看生成的 SQL，或 .execute 执行
  *
  * 非分组聚合: AggregateQuery[Long] → executeSingle 返回 Long
  * 分组聚合:   AggregateQuery[(K, Long)] → execute 返回 List[(K, Long)]
  */
final class AggregateQuery[R](
  private[jooq] val queryBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[R],
  private[jooq] val dialect: SQLDialect
) {
  def sql: String
  def sqlWithParams: String

  // 执行并返回单值 (用于非分组聚合)
  def executeSingle: ZIO[DbContext, SQLException, R]

  // 执行并返回列表 (用于分组聚合)
  def execute: ZIO[DbContext, SQLException, List[R]]
}
```

## 5. Action 类型设计

### 5.1 InsertAction[T]

```scala
/** 插入操作 */
final class InsertAction[T](
  private[jooq] val actionBuilder: DSLContext => InsertSetMoreStep[Record],
  private[jooq] val dialect: SQLDialect
) {
  def sql: String
  def execute: ZIO[DbContext, SQLException, Long]

  // 返回生成的值
  def returningGenerated[R](f: T => R): InsertReturning[R]
}

/** 带返回值的插入 */
final class InsertReturning[R](
  private[jooq] val actionBuilder: DSLContext => ResultQuery[Record],
  private[jooq] val decoder: Decoder[R],
  private[jooq] val dialect: SQLDialect
) {
  def sql: String
  def execute: ZIO[DbContext, SQLException, R]
  def executeOption: ZIO[DbContext, SQLException, Option[R]]
}
```

### 5.2 UpdateAction[T]

```scala
/** 更新操作 */
final class UpdateAction[T](
  private[jooq] val actionBuilder: DSLContext => UpdateConditionStep[Record],
  private[jooq] val dialect: SQLDialect
) {
  def sql: String
  def execute: ZIO[DbContext, SQLException, Long]  // 返回影响行数
}
```

### 5.3 DeleteAction[T]

```scala
/** 删除操作 */
final class DeleteAction[T](
  private[jooq] val actionBuilder: DSLContext => DeleteConditionStep[Record],
  private[jooq] val dialect: SQLDialect
) {
  def sql: String
  def execute: ZIO[DbContext, SQLException, Long]  // 返回影响行数
}
```

## 6. 用户使用示例

```scala
val query = Query.h2

// ========== 基础查询 ==========

// TableQuery[User]
val q1 = query[User]
q1.sql      // "SELECT * FROM users"
q1.execute  // ZIO[..., List[User]]

// ========== 过滤 ==========

// FilteredQuery[User]
val q2 = query[User].filter(_.age > 18)
q2.sql      // "SELECT * FROM users WHERE age > 18"
q2.execute  // ZIO[..., List[User]]

// 过滤后可以继续
val q3 = q2.sortBy(_.name).take(10)  // SortedQuery -> LimitedQuery
q3.sql      // "SELECT * FROM users WHERE age > 18 ORDER BY name LIMIT 10"

// ========== 投影 ==========

// MappedQuery[(String, Int)]
val q4 = query[User].map(u => (u.name, u.age))
q4.sql      // "SELECT name, age FROM users"
q4.execute  // ZIO[..., List[(String, Int)]]

// 过滤后投影
val q5 = query[User].filter(_.age > 18).map(_.name)  // MappedQuery[String]

// ========== 聚合 (统一模式) ==========

// 非分组聚合: AggregateQuery[Long]
val a1 = query[User].count
a1.sql            // "SELECT COUNT(*) FROM users"
a1.executeSingle  // ZIO[..., Long]

val a2 = query[User].filter(_.age > 18).sum(_.age)
a2.sql            // "SELECT SUM(age) FROM users WHERE age > 18"
a2.executeSingle  // ZIO[..., BigDecimal]

// 分组聚合: AggregateQuery[(String, Long)]
val a3 = query[User].groupBy(_.department).count
a3.sql      // "SELECT department, COUNT(*) FROM users GROUP BY department"
a3.execute  // ZIO[..., List[(String, Long)]]

// ========== 写操作 ==========

// InsertAction[User]
val w1 = query[User].insert(user)
w1.sql      // "INSERT INTO users ..."
w1.execute  // ZIO[..., Long] (affected rows)

// InsertReturning[Long]
val w2 = query[User].insert(user).returningGenerated(_.id)
w2.sql      // "INSERT INTO users ... RETURNING id"
w2.execute  // ZIO[..., Long] (generated id)

// UpdateAction (条件更新)
val w3 = query[User].filter(_.id == 1).update(_.copy(name = "new"))
w3.sql      // "UPDATE users SET name = 'new' WHERE id = 1"
w3.execute  // ZIO[..., Long] (affected rows)

// DeleteAction (条件删除)
val w4 = query[User].filter(_.age < 18).delete
w4.sql      // "DELETE FROM users WHERE age < 18"
w4.execute  // ZIO[..., Long] (affected rows)

// ========== 类型安全 (编译期检查) ==========

// 编译错误示例:
query[User].map(_.name).filter(_.age > 18)  // ❌ MappedQuery 没有 filter
query[User].sortBy(_.age).map(_.name)       // ❌ SortedQuery 没有 map
query[User].map(_.name).update(...)         // ❌ MappedQuery 没有 update
query[User].groupBy(_.dept).filter(...)     // ❌ GroupedQuery 没有 filter
```

## 7. 实现状态

**✅ 已完成**

### Phase 1: 核心类型 ✅
1. ✅ 定义 `Executable` trait - `zio.jooq.query.Executable`
2. ✅ 实现 `TableQuery[T]` - `zio.jooq.query.TableQuery`
3. ✅ 实现 `FilteredQuery[T]` - `zio.jooq.query.FilteredQuery`
4. ✅ 更新宏生成正确的返回类型 - `zio.jooq.macro.QueryStepMacro`

### Phase 2: 其他查询类型 ✅
1. ✅ 实现 `MappedQuery[R]` - `zio.jooq.query.MappedQuery`
2. ✅ 实现 `SortedQuery[T]` - `zio.jooq.query.SortedQuery`
3. ✅ 实现 `LimitedQuery[T]` - `zio.jooq.query.LimitedQuery`
4. ✅ 实现 `DistinctQuery[T]` - `zio.jooq.query.DistinctQuery`
5. ✅ 实现 `AggregateQuery[R]` - `zio.jooq.query.AggregateQuery`

### Phase 3: Action 类型重构 ✅
1. ✅ 拆分 `JooqAction` 为独立类型:
   - `zio.jooq.action.InsertAction`
   - `zio.jooq.action.UpdateAction`
   - `zio.jooq.action.DeleteAction`
2. ✅ 重构 `InsertReturning` - `zio.jooq.action.InsertReturning`

### Phase 4: 清理 ✅
1. ✅ 旧类型保留用于向后兼容 (`JooqQuery`, `JooqAction`)
2. ✅ 更新所有测试 - 40 tests passing
3. ✅ 更新文档

## 8. API 设计

### 聚合查询

非分组聚合返回 `AggregateQuery[R]`，`.execute` 返回单值：
```scala
query[User].count.execute        // ZIO[DbContext, SQLException, Long]
query[User].sum(_.age).execute   // ZIO[DbContext, SQLException, BigDecimal]
query[User].count.sql            // 获取 SQL 字符串
```

分组聚合通过 `GroupedQuery`，`.count` 等方法返回列表：
```scala
query[User].groupBy(_.dept).count  // ZIO[..., List[(String, Long)]]
```

### 类型安全

类型系统在编译期检查无效操作:
```scala
query[User].map(_.name).filter(...)  // 编译错误: MappedQuery 没有 filter
query[User].sortBy(_.age).map(...)   // 编译错误: SortedQuery 没有 map
```
