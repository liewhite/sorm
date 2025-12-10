# Sorm SQL 功能缺口分析报告

**审查日期**: 2025-12-10
**审查范围**: AST、Dialect、DSL 对 SQL 标准功能的支持情况
**审查目标**: 识别缺失的重要 SQL 功能（排除过于冷门的特性）

---

## 执行摘要

Sorm 的 AST 和 H2 Dialect 实现了基础的 SQL 功能，但在一些重要的 SQL 标准特性上存在明显缺口。根据重要性和使用频率，我们将缺失功能分为三个优先级。

### 评估方法

- ✅ **已完整实现**: AST + Dialect + DSL 都支持
- ⚠️ **部分实现**: AST 支持但 DSL 未暴露，或仅标识 Feature 但未实现
- ❌ **完全缺失**: AST/Dialect/DSL 都不支持

---

## 一、已实现的功能 (Current State)

### 核心 DML 操作
- ✅ SELECT (基本查询)
- ✅ INSERT / INSERT ALL
- ✅ UPDATE
- ✅ DELETE

### 查询过滤和转换
- ✅ WHERE 条件 (filter)
- ✅ ORDER BY (sortBy/sortByDesc)
- ✅ NULLS FIRST/LAST
- ✅ LIMIT/OFFSET (take/drop)
- ✅ DISTINCT
- ✅ 投影 (map)

### 聚合功能
- ✅ COUNT/SUM/AVG/MIN/MAX
- ✅ GROUP BY
- ✅ HAVING (AST 支持)

### 表达式
- ✅ 算术运算 (+, -, *, /, %)
- ✅ 比较运算 (=, <>, <, <=, >, >=)
- ✅ 逻辑运算 (AND, OR, NOT)
- ✅ IN / BETWEEN
- ✅ IS NULL / IS NOT NULL
- ✅ CASE WHEN
- ✅ LIKE / ILIKE (AST 支持)
- ✅ 字符串拼接 (||)

### DDL
- ✅ CREATE TABLE
- ✅ 列约束 (NOT NULL, DEFAULT, AUTO_INCREMENT)
- ✅ PRIMARY KEY

### 高级功能 (部分)
- ⚠️ JOIN (AST 完整支持，但 DSL 完全未暴露)
- ⚠️ 子查询 (AST 支持 SubqueryExpr/SubqueryFrom，DSL 未暴露)
- ⚠️ 通用函数调用 (AST 的 FunctionCall，DSL 未暴露)

---

## 二、缺失的重要功能 (Gap Analysis)

根据 SQL 使用频率和重要性，分为 P0/P1/P2 三个优先级。

---

### 🔴 P0 - Critical (核心功能，严重影响可用性)

#### 1. JOIN 的 DSL 支持 ✅ **已实现**

**现状**:
- ✅ AST 完整支持: `JoinClause`, `JoinType` (Inner/Left/Right/Full/Cross)
- ✅ Dialect 正确渲染 JOIN SQL
- ✅ **DSL 已完整暴露**: 用户可以类型安全地使用 JOIN

**实现细节**:
- `TableQuery.join()/leftJoin()/rightJoin()` → `JoinBuilder`
- `JoinBuilder.on(condition)` → `JoinedQuery[L, R]`
- `JoinedQuery` 支持 filter, map, sortBy, take, drop, distinct

**用户 API**:
```scala
// ✅ 已可用：
query[User]
  .join(query[Order])
  .on((u, o) => u.id === o.userId)
  .filter((u, o) => o.total > 100)
  .map((u, o) => (u.name, o.total))
  .execute

// ✅ 支持 LEFT/RIGHT JOIN
query[User]
  .leftJoin(query[Order])
  .on((u, o) => u.id === o.userId)
  .execute  // 返回 List[(User, Order)]
```

**测试覆盖**: 7 个 JOIN 测试全部通过 (QuerySpec.scala:1179-1273)

---

#### 2. UNION / UNION ALL / INTERSECT / EXCEPT ❌

**现状**:
- AST **不支持**: 没有 `UnionStmt` / `IntersectStmt` / `ExceptStmt`
- Dialect 未实现
- DSL 未暴露

**影响**:
- 用户无法合并多个查询结果
- 无法进行集合运算

**示例**:
```sql
-- 希望做到：
SELECT * FROM users WHERE age < 18
UNION
SELECT * FROM users WHERE age >= 65

-- 或：
SELECT id FROM active_users
INTERSECT
SELECT id FROM premium_users
```

**DSL 设计建议**:
```scala
val minors = query[User].filter(_.age < 18)
val seniors = query[User].filter(_.age >= 65)

// UNION (去重)
minors.union(seniors).execute

// UNION ALL (不去重)
minors.unionAll(seniors).execute

// INTERSECT
activeUsers.intersect(premiumUsers).execute

// EXCEPT
allUsers.except(bannedUsers).execute
```

**所需工作**:
1. AST 添加 `SetOperationStmt` (包含 UNION/INTERSECT/EXCEPT)
2. Dialect 实现渲染逻辑
3. DSL 添加 `.union()` / `.unionAll()` / `.intersect()` / `.except()` 方法
4. 类型检查：确保两个查询返回相同的列类型

---

#### 3. 字符串函数的 DSL 支持 ⚠️

**现状**:
- AST 有 `BinaryOperator.Like` / `BinaryOperator.ILike` / `BinaryOperator.Concat`
- AST 有 `FunctionCall` (通用函数调用)
- **DSL 宏未解析字符串方法调用**

**影响**:
- 用户无法进行常见的字符串过滤和操作
- LIKE 是 SQL 中非常高频的操作

**示例 - 用户无法做到**:
```scala
// 希望做到：
query[User].filter(_.name.startsWith("A"))  // LIKE 'A%'
query[User].filter(_.email.contains("gmail"))  // LIKE '%gmail%'
query[User].filter(_.name.like("A%"))
query[User].map(u => u.firstName ++ " " ++ u.lastName)  // CONCAT

// 当前：完全不支持
```

**所需工作**:
1. 在 QueryStepMacro 中扩展条件解析，支持 `.startsWith()` / `.contains()` / `.endsWith()`
2. 添加自定义扩展方法 `.like()` / `.ilike()`
3. 支持字符串拼接操作符 `++` 或 `concat()`
4. 支持更多字符串函数: UPPER/LOWER/TRIM/SUBSTRING/LENGTH

**建议 API**:
```scala
// 扩展方法
extension (s: String) {
  def like(pattern: String): Boolean = ???  // 宏展开为 BinaryOp.Like
  def ilike(pattern: String): Boolean = ???
}

// 或直接支持 Scala 字符串方法
query[User].filter(_.name.startsWith("A"))  // 宏自动转换为 LIKE 'A%'
```

---

#### 4. Raw SQL 逃生舱口 ✅ **已实现**

**现状**:
- ✅ 完整的 Raw SQL API
- ✅ 类型安全的结果解码
- ✅ 参数化查询支持

**实现细节**:
- `Query.raw[T](sql, params)` 方法 (Query.scala)
- `RawQuery[T]` 类提供多种执行模式

**用户 API**:
```scala
// ✅ 已可用：参数化查询
query.raw[User](
  "SELECT * FROM users WHERE age > ? AND status = ?",
  params = List(18, "active")
).execute  // 返回 List[User]

// ✅ 单条记录
query.raw[User](
  "SELECT * FROM users WHERE id = ?",
  List(123)
).executeSingle  // 返回 User (失败如果不是恰好一条)

// ✅ 可选记录
query.raw[User](
  "SELECT * FROM users WHERE email = ?",
  List("user@example.com")
).executeOption  // 返回 Option[User]

// ✅ 投影查询
query.raw[(String, Int)](
  "SELECT name, age FROM users"
).execute  // 返回 List[(String, Int)]
```

**注意**: 目前不支持 `.toAST` 或 `Query.fromAST()`，但 Raw SQL 已足够作为逃生舱口。

---

### 🟡 P1 - High (重要功能，影响高级用例)

#### 5. CTE (Common Table Expression) ❌

**现状**:
- AST **不支持**: 没有 `WithClause` 或 CTE 相关结构
- Feature 已标识 `Feature.CTE`，H2Dialect 声明支持，但实际未实现
- DSL 未暴露

**影响**:
- 用户无法构建复杂的递归查询
- 无法提升查询可读性 (将子查询提取为 CTE)
- 某些场景下性能优化受限

**示例**:
```sql
-- 希望做到：
WITH regional_sales AS (
  SELECT region, SUM(amount) AS total_sales
  FROM orders
  GROUP BY region
)
SELECT * FROM regional_sales WHERE total_sales > 1000
```

**DSL 设计建议**:
```scala
val regionalSales = query[Order]
  .groupBy(_.region)
  .sum(_.amount)
  .as("regional_sales")

query
  .from(regionalSales)
  .filter(_.total_sales > 1000)
  .execute
```

**所需工作**:
1. AST 添加 `WithClause` 和 `CteDefinition`
2. 修改 `SelectStmt` 支持 WITH 子句
3. Dialect 实现 CTE 渲染
4. DSL 添加 `.with()` 或 `.as()` 方法

**优先级说明**:
- 不如 JOIN 紧急，但对复杂查询很重要
- 可以通过子查询临时绕过，但影响可读性

---

#### 6. 窗口函数 (Window Functions) ❌

**现状**:
- AST **不支持**: 没有 `WindowExpr` / `OverClause` / `PartitionBy` 等
- Feature 已标识 `Feature.WindowFunctions`，但完全未实现
- DSL 未暴露

**影响**:
- 用户无法进行排名 (ROW_NUMBER, RANK, DENSE_RANK)
- 无法计算移动平均、累计和等分析型查询
- 某些复杂查询必须用子查询模拟，性能差

**示例**:
```sql
-- 希望做到：
SELECT
  name,
  department,
  salary,
  ROW_NUMBER() OVER (PARTITION BY department ORDER BY salary DESC) AS rank
FROM employees
```

**DSL 设计建议**:
```scala
query[Employee]
  .map { e =>
    (
      e.name,
      e.department,
      e.salary,
      rowNumber().over(
        partitionBy = e.department,
        orderBy = e.salary.desc
      )
    )
  }
  .execute
```

**所需工作**:
1. AST 添加窗口函数节点:
   - `WindowFunction` (ROW_NUMBER, RANK, DENSE_RANK, LAG, LEAD, FIRST_VALUE, LAST_VALUE)
   - `OverClause` (PARTITION BY, ORDER BY, ROWS/RANGE)
2. Dialect 实现窗口函数渲染
3. DSL 添加窗口函数 API

**优先级说明**:
- 主要用于分析型查询，不是 OLTP 核心功能
- 但对数据分析、报表生成非常重要
- 可以用子查询临时绕过，但性能差

---

#### 7. 数学函数 ❌

**现状**:
- AST 只有算术运算符 (+, -, *, /, %)
- 没有 ABS, ROUND, CEIL, FLOOR, POWER, SQRT 等
- 可以通过 `FunctionCall` 间接支持，但 DSL 未暴露

**影响**:
- 用户无法进行常见的数学计算
- 某些业务逻辑必须在应用层实现，影响性能

**示例**:
```scala
// 希望做到：
query[Order].map(o => Math.abs(o.balance))
query[Product].filter(p => Math.round(p.price) > 100)
```

**所需工作**:
1. 利用现有的 `FunctionCall`，在宏中识别 `Math.*` 调用
2. 或添加自定义扩展方法 (推荐):
```scala
extension (n: Int) {
  def abs: Int = ???  // 宏展开为 FunctionCall("ABS", List(n))
}
```

---

#### 8. 日期/时间函数 ❌

**现状**:
- AST 没有日期/时间函数
- 用户无法进行日期计算、格式化等操作

**影响**:
- 日期过滤和计算是高频需求 (如"最近30天的订单")
- 必须在应用层处理，影响性能

**示例**:
```scala
// 希望做到：
import java.time.*

query[Order]
  .filter(o => o.createdAt > LocalDate.now().minusDays(30))

query[Event]
  .map(e => e.timestamp.toLocalDate)
  .execute
```

**所需工作**:
1. AST 添加日期函数 (或通过 FunctionCall)
2. 宏支持 `java.time.*` / `LocalDate.now()` 等调用
3. Dialect 正确渲染数据库特定的日期函数 (如 H2 的 `CURRENT_DATE()`, PG 的 `NOW()`)

---

#### 9. HAVING 子句的 DSL 支持 ⚠️ **部分实现，需要类型安全化**

**现状**:
- ✅ AST 支持: `SelectStmt` 有 `having: Option[ValueExpr]`
- ✅ Dialect 正确渲染
- ⚠️ DSL 已暴露但不够类型安全: `GroupedQuery.having(condition: ValueExpr)` 存在
  - 问题：接受 AST 节点而非类型安全的 lambda

**当前可用但不理想**:
```scala
// ⚠️ 需要手动构建 AST
query[Order]
  .groupBy(_.customerId)
  .sum(_.amount)
  .having(BinaryOp(ColumnRef("sum"), BinaryOperator.Gt, Literal(1000)))  // 不类型安全
```

**目标 API**（需要实现）:
```scala
// ✅ 类型安全的 lambda
query[Order]
  .groupBy(_.customerId)
  .sum(_.amount)
  .having((customerId, totalAmount) => totalAmount > 1000)  // 自动推导类型
  .execute

// 生成 SQL:
// SELECT customer_id, SUM(amount)
// FROM orders
// GROUP BY customer_id
// HAVING SUM(amount) > 1000
```

**所需工作**:
1. 在 `GroupedAggregateQuery` 上添加宏方法 `.having(inline lambda)`
2. 宏解析 lambda 并转换为 AST（需要推导聚合列名）

---

#### 10. UPSERT (INSERT ... ON CONFLICT) ⚠️

**现状**:
- AST **不支持**: `InsertStmt` 没有 ON CONFLICT 子句
- Feature 已标识 `Feature.Upsert`，但未实现
- DSL 未暴露

**影响**:
- 用户无法原子地执行"存在则更新，不存在则插入"操作
- 必须手动用 SELECT + INSERT/UPDATE 模拟，存在竞态条件

**示例**:
```sql
-- PostgreSQL:
INSERT INTO users (id, name, age) VALUES (1, 'Alice', 25)
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, age = EXCLUDED.age

-- MySQL:
INSERT INTO users (id, name, age) VALUES (1, 'Alice', 25)
ON DUPLICATE KEY UPDATE name = VALUES(name), age = VALUES(age)
```

**DSL 设计建议**:
```scala
query[User]
  .insert(User(1, "Alice", 25))
  .onConflict(_.id)  // 冲突键
  .doUpdate((existing, excluded) => excluded)  // 更新策略
  .execute
```

**所需工作**:
1. AST 添加 UPSERT 支持 (需考虑多数据库差异)
2. Dialect 实现数据库特定的渲染
3. DSL 添加 `.onConflict()` API

**优先级说明**:
- 对于需要幂等写入的场景很重要
- 但可以通过业务逻辑临时绕过

---

### 🟢 P2 - Medium (Nice to have，提升用户体验)

#### 11. EXISTS / NOT EXISTS 子查询 ❌

**现状**:
- AST 不支持 `ExistsExpr`
- 可以部分用 IN 子查询替代，但语义不同

**示例**:
```sql
SELECT * FROM users u
WHERE EXISTS (SELECT 1 FROM orders o WHERE o.user_id = u.id)
```

**DSL 设计**:
```scala
query[User].filter { u =>
  exists(query[Order].filter(_.userId === u.id))
}
```

---

#### 12. LATERAL JOIN ❌

**现状**:
- AST 不支持

**影响**:
- LATERAL JOIN 是高级功能，用于关联子查询
- 使用频率较低，优先级不高

---

#### 13. 数组/JSON 操作符 ⚠️

**现状**:
- AST 支持 `DataType.Json` / `DataType.Jsonb`
- Feature 标识 `Feature.JsonOperators`
- **无 JSON 操作符** (如 PG 的 `->`, `->>`, `@>`)

**影响**:
- 用户无法查询 JSON 字段内部的值
- JSON 数据必须整体读取后在应用层解析

---

#### 14. DISTINCT ON (PostgreSQL 特定) ❌

**现状**:
- AST 只支持全局 DISTINCT，不支持 `DISTINCT ON (col1, col2)`

**影响**:
- 某些去重场景需要用窗口函数模拟

---

#### 15. LIMIT ... WITH TIES ❌

**现状**:
- AST 的 LIMIT 是简单的行数限制
- 不支持 `FETCH FIRST n ROWS WITH TIES` (返回并列结果)

**影响**:
- 某些排名查询需要特殊处理

---

#### 16. 事务隔离级别控制 ❌

**现状**:
- 只有基本的事务支持 (通过 ZIO 的 `connection.transactionally`)
- 无法设置隔离级别 (READ COMMITTED, REPEATABLE READ, SERIALIZABLE)

**影响**:
- 用户无法针对不同场景优化并发控制

---

#### 17. 批量操作优化 ❌

**现状**:
- `insertAll` 支持批量插入
- **无批量更新/删除**

**示例**:
```scala
// 希望做到：
query[User].updateAll(List(
  (_.id === 1, _.age := 26),
  (_.id === 2, _.age := 27)
))
// 生成一条 SQL (或批量执行)

// 当前：只能循环调用 update，N 次网络往返
```

---

## 三、不需要支持的功能 (Out of Scope)

根据用户要求，以下功能可以暂不支持：

1. ❌ 子查询 (用户明确指出可忽略) - **但实际上 AST 已支持，只是 DSL 未暴露**
2. ❌ 存储过程调用 (过于冷门)
3. ❌ 触发器定义 (DDL 高级功能)
4. ❌ 视图定义 (DDL 高级功能)
5. ❌ 全文搜索 (数据库特定)
6. ❌ 地理空间查询 (PostGIS 等扩展)

---

## 四、H2 Dialect 特定问题

### H2 已支持的功能
- ✅ LIMIT/OFFSET
- ✅ NULLS FIRST/LAST
- ✅ AUTO_INCREMENT
- ✅ ILIKE (实际支持)
- ⚠️ CTE (声明支持但未实现)

### H2 不支持的功能 (数据库限制)
- ❌ RETURNING 子句 (H2 不支持，需用 RETURN_GENERATED_KEYS)
- ❌ 某些窗口函数 (H2 支持有限)

### 潜在问题
1. **RETURNING 的处理**: 代码标记 H2 支持 `Feature.Returning`，但注释说"H2 不支持 RETURNING 语法"
   - 建议：移除 `Feature.Returning` 或明确说明这是通过 JDBC 的 `RETURN_GENERATED_KEYS` 模拟

2. **CTE 声明但未实现**: Feature 声明支持，但 AST 不存在 CTE 节点
   - 建议：移除 `Feature.CTE` 或实现它

---

## 五、总结和建议

### 功能覆盖率

| 类别 | 已实现 | 部分实现 | 缺失 | 覆盖率 |
|------|-------|---------|-----|-------|
| 基础 DML | 4/4 | 0 | 0 | 100% |
| 基础查询 | 7/7 | 0 | 0 | 100% |
| 聚合 | 6/6 | 0 | 0 | 100% |
| 表达式 | 9/12 | 3 | 0 | 75% |
| 高级查询 | 0/5 | 2 | 3 | 0% |
| 函数 | 0/3 | 1 | 2 | 0% |
| DDL | 1/2 | 0 | 1 | 50% |
| **总计** | **27/39** | **6/39** | **6/39** | **69%** |

### 优先级推荐

**已完成 (P0)**:
1. ✅ **JOIN DSL** (完整实现，含测试)
2. ✅ **Raw SQL API** (完整实现)

**立即实施 (P0 剩余)**:
3. **字符串函数** (高频需求，工作量中等)
4. **UNION/INTERSECT/EXCEPT** (SQL 标准功能)

**短期规划 (3个月内, P1)**:
5. HAVING 类型安全化 (重构现有 API)
6. 数学/日期函数

**中期规划 (6个月内, P1)**:
7. CTE
8. 窗口函数
9. UPSERT

**长期规划 (P2)**:
- EXISTS 子查询
- JSON 操作符
- 批量操作优化
- 事务隔离级别

### 架构改进建议

1. **统一 Feature 管理**
   - 清理虚假的 Feature 标识 (如未实现的 CTE)
   - Feature 应该反映真实的实现状态

2. **扩展点文档化**
   - 编写 `docs/extension-guide.md`
   - 说明如何添加新函数、新操作符

3. **分层渲染**
   - 将 FunctionCall 渲染逻辑从 Dialect 基类抽出
   - 允许用户注册自定义函数

4. **逃生舱口 (Escape Hatch)**
   - 必须添加 Raw SQL 支持
   - 考虑添加 `.toAST` / `.modifyAST(f)` 让用户手动调整

### 最小可行功能集 (MVP+)

如果要让 Sorm 成为生产可用的 ORM，建议至少支持：
1. ✅ 基础 CRUD (已支持)
2. ✅ 过滤/排序/分页 (已支持)
3. ✅ 聚合/分组 (已支持)
4. ✅ **JOIN** (已完成)
5. ❌ **字符串函数 (LIKE)** (Critical - 需实现)
6. ✅ **Raw SQL** (已完成)
7. ⚠️ UNION (High - 需实现)
8. ⚠️ 子查询 (High - AST 已支持，DSL 未暴露)

**当前 MVP+ 完成度**: 6/8 (75%)

---

**文档更新**: 2025-12-10
**建议后续行动**:
1. ✅ JOIN DSL - 已完成
2. ✅ Raw SQL API - 已完成
3. 🔨 实现字符串函数 DSL（宏扩展）
4. 🔨 实现 UNION/INTERSECT/EXCEPT（AST + Dialect + DSL）
5. 🔨 重构 HAVING 为类型安全 API
6. 🔨 清理虚假的 Feature 标识
