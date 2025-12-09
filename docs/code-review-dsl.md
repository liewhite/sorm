# Sorm DSL 代码审查报告

**审查日期**: 2025-12-10
**审查范围**: DSL 易用性、通用性、扩展性
**审查视角**: 用户角度（框架使用者和扩展者）

---

## 执行摘要

Sorm 是一个类型安全的 Scala ORM 框架，采用 AST 中间表示 + Dialect 渲染的架构。整体设计清晰，编译时安全性强，但在**扩展性**和**通用性**方面存在一些关键问题需要改进。

### 评级总览

| 维度 | 评分 | 说明 |
|------|------|------|
| **易用性** | 8/10 | DSL 简洁直观，但缺少文档 |
| **通用性** | 6/10 | 缺少 JOIN、子查询等核心 SQL 功能 |
| **扩展性** | 5/10 | 扩展复杂，需要修改多个层次 |
| **类型安全** | 9/10 | 编译时检查很强 |
| **架构清晰度** | 9/10 | 分层清晰，职责明确 |

---

## 一、易用性评估

### ✅ 优点

#### 1. DSL 简洁直观
```scala
// 查询操作链式组合，符合直觉
query[User]
  .filter(_.age > 18)
  .sortBy(_.name)
  .take(10)
  .execute

// 聚合操作类型安全
query[User].groupBy(_.department).count.execute
// 返回 ZIO[DbContext, SQLException, List[(String, Long)]]
```

#### 2. 类型状态机设计优秀
```scala
TableQuery[T]      → filter/map/sortBy/groupBy/count/insert/update/delete
FilteredQuery[T]   → map/sortBy/groupBy/count/update/delete  // ❌ 不能 filter 两次
MappedQuery[R]     → sortBy/take/drop/distinct                // ❌ 不能 filter（列变了）
```
**评价**：防止无效操作在编译时报错，这是非常好的设计。

#### 3. 返回类型清晰
```scala
.count.execute          // ZIO[DbContext, SQLException, Long]
.sum(_.age).execute     // ZIO[DbContext, SQLException, Option[BigDecimal]]
.execute                // ZIO[DbContext, SQLException, List[T]]
.executeSingle          // ZIO[DbContext, SQLException, T]
.executeOption          // ZIO[DbContext, SQLException, Option[T]]
```

### ⚠️ 问题

#### 1. 缺少使用文档
- README.md 只有简单示例
- **没有明确说明哪些 SQL 操作支持**
- 没有完整的 API 参考文档
- 用户需要看源码才能知道支持什么功能

**建议**：
```markdown
# 需要补充的文档
docs/
  ├── user-guide.md        # 用户指南：基础查询、CRUD、聚合
  ├── api-reference.md     # API 参考：所有 Query 类型的方法
  ├── extension-guide.md   # 扩展指南：如何添加新类型、新SQL语法
  └── migration-from-*.md  # 从其他 ORM 迁移指南
```

#### 2. lift/liftQuery 的限制不明确
```scala
// lift 目前只支持字面量，但文档没说明
query[User].filter(_.age > lift(18))  // ✅ 可以
val threshold = 18
query[User].filter(_.age > lift(threshold))  // ❓ 是否支持？

// liftQuery 的行为也不明确
val ids = List(1, 2, 3)
query[User].filter(u => liftQuery(ids).contains(u.id))  // ❓ 生成 IN 子句吗？
```

**建议**：在文档中明确说明 lift/liftQuery 的语义和限制。

#### 3. 错误信息不够友好
当用户尝试不支持的操作时，宏报错信息可能不够清晰：
```scala
// 用户可能尝试：
query[User].map(_.name).filter(_ == "Alice")
// 错误：value filter is not a member of MappedQuery[String]

// 更好的错误信息应该是：
// "Cannot call filter on MappedQuery. Projection (map) changes the schema.
//  Consider applying filter before map."
```

---

## 二、通用性评估

### ❌ 严重缺陷：缺少核心 SQL 功能

#### 1. 没有 JOIN 支持
```scala
// 用户无法表达：
SELECT u.name, o.total
FROM users u
INNER JOIN orders o ON u.id = o.user_id
WHERE o.total > 100
```

**影响**：这是 ORM 的核心功能，缺少会导致用户无法处理关联查询。

**AST 层已经支持 JOIN**（`JoinClause`, `JoinType`），但 DSL 层未暴露。

**建议**：
```scala
// 设计 JOIN DSL
query[User]
  .join(query[Order])
  .on((u, o) => u.id == o.userId)
  .filter((u, o) => o.total > 100)
  .map((u, o) => (u.name, o.total))
  .execute
```

#### 2. 没有子查询支持
```scala
// 用户无法表达：
SELECT * FROM users
WHERE age > (SELECT AVG(age) FROM users)
```

**AST 层已经支持子查询**（`SubqueryExpr`, `SubqueryFrom`），但 DSL 层未暴露。

**建议**：
```scala
val avgAge = query[User].avg(_.age)  // AggregateQuery[Option[BigDecimal]]
query[User].filter(u => u.age > avgAge).execute  // 子查询
```

#### 3. 复杂表达式支持不足
```scala
// 缺少 CASE WHEN
query[User].map(u =>
  if u.age < 18 then "Minor"
  else if u.age < 65 then "Adult"
  else "Senior"
).execute  // ❌ 不支持

// 缺少字符串操作
query[User].filter(_.name.contains("Alice"))  // ❌ 不支持
query[User].filter(_.email.like("%@gmail.com"))  // ❌ 不支持

// 缺少数学函数
query[Order].map(o => Math.abs(o.total)).execute  // ❌ 不支持
```

**AST 层已经支持 CASE WHEN**（`CaseExpr`）和函数调用（`FunctionCall`），但宏解析不支持。

#### 4. 缺少 UNION/INTERSECT/EXCEPT
```scala
val adults = query[User].filter(_.age >= 18)
val seniors = query[User].filter(_.age >= 65)
val adultNotSenior = adults.except(seniors).execute  // ❌ 不支持
```

---

## 三、扩展性评估

### ⚠️ 主要问题：扩展路径不清晰

#### 1. 添加新的 SQL 语法需要改多处

**场景**：用户想支持 `LIKE` 操作符

需要修改的地方：
1. **AST 层**：无需修改（已有 `BinaryOperator.Like`）
2. **宏层**：修改 `QueryStepMacro.parseConditionToAST`，添加对 `.like()` 的解析
3. **Dialect 层**：修改 `renderBinaryOp`，添加 `LIKE` 的渲染
4. **DSL 扩展**：可能需要为 String 添加隐式转换

**复杂度**：中等

**问题**：
- 没有文档指导如何扩展
- 需要理解宏代码（Scala 3 宏门槛高）
- 改动跨越多个模块

**建议**：
- 提供 `docs/extension-guide.md`，详细说明扩展步骤
- 提供示例：如何添加一个新操作符（如 `ILIKE`）
- 考虑引入插件机制，允许用户注册自定义操作符

#### 2. 添加新数据库类型的路径不清晰

**场景**：用户想支持 PostgreSQL 的 `JSONB` 类型

需要做的：
1. 定义 Scala 类型（如 `case class JsonB(value: String)`）
2. 实现 `Decoder[JsonB]` 和 `Encoder[JsonB]`
3. 添加 `SqlType.JsonB`（可能需要）
4. 在 Dialect 中处理 JsonB 的类型映射

**问题**：
- 文档没有说明如何做
- 用户需要深入理解 Codec 机制
- 不清楚是否需要修改 Schema 模块

**建议**：
```markdown
# docs/extension-guide.md

## 添加新的数据类型

1. 定义 Scala 类型：
   ```scala
   case class JsonB(value: io.circe.Json)
   ```

2. 实现 Decoder：
   ```scala
   given Decoder[JsonB] = (rs, i) =>
     JsonB(io.circe.parser.parse(rs.getString(i + 1)).toOption.get)
   ```

3. 实现 Encoder：
   ```scala
   given Encoder[JsonB] = (ps, i, v) =>
     ps.setObject(i, v.value.noSpaces, java.sql.Types.OTHER)
   ```

4. 如果需要 Schema 支持，添加 SqlType：
   ```scala
   enum SqlType:
     // ...
     case JsonB
   ```
```

#### 3. 无法绕过 DSL 直接执行 SQL

**场景**：用户遇到 DSL 不支持的复杂查询，想直接写 SQL

```scala
// 用户希望有这样的 API：
query.raw[User](
  """
  SELECT * FROM users
  WHERE age > ? AND name ILIKE ?
  LIMIT 10
  """,
  params = List(18, "%alice%")
).execute

// 或者
query.unsafe(
  SelectStmt(
    columns = List(AllColumns()),
    from = TableRef("users"),
    where = Some(BinaryOp(ColumnRef("age"), BinaryOperator.Gt, Literal(18)))
  )
).execute
```

**现状**：没有这样的逃生舱口（escape hatch）。

**影响**：
- 用户被锁死在 DSL 内
- 遇到不支持的功能时无法工作
- 迫使用户使用其他库或直接用 JDBC

**建议**：
```scala
// 在 Query 对象上添加：
object Query {
  // 原始 SQL（类型不安全，但必要时可用）
  def raw[T: Decoder](sql: String, params: List[Any] = Nil): RawQuery[T]

  // 从 AST 直接构建（类型安全，但需要理解 AST）
  def fromAST[T: Decoder](stmt: SelectStmt): Executable[T]
}
```

### ✅ 优点：好的扩展点

#### 1. Codec 扩展机制优秀
```scala
// 用户可以轻松添加自定义类型
case class Email(value: String)

given Decoder[Email] = (rs, i) => Email(rs.getString(i + 1))
given Encoder[Email] = (ps, i, v) => ps.setString(i, v.value)

// 自动支持 derives
case class User(id: Long, email: Email) derives Decoder
```
**评价**：这是非常好的设计，利用了 Scala 3 的类型类特性。

#### 2. Dialect 扩展机制良好
```scala
// 用户可以添加新数据库支持
object PostgresDialect extends Dialect {
  val name = "PostgreSQL"
  val supportedFeatures = Set(Feature.Returning, ...)

  override def renderSelect(stmt: SelectStmt): RenderedSQL = ...
}
```
**问题**：缺少文档和示例。

#### 3. AST 设计可扩展
```scala
// AST 使用 ADT，易于扩展
sealed trait ValueExpr
case class ColumnRef(...) extends ValueExpr
case class BinaryOp(...) extends ValueExpr
// 用户可以添加自定义节点（如果开放 sealed）
```
**问题**：`sealed trait` 阻止用户扩展。

**建议**：考虑开放部分 AST 节点，或提供扩展点：
```scala
// 允许用户注册自定义表达式
case class CustomExpr(
  name: String,
  args: List[ValueExpr],
  renderer: Dialect => String
) extends ValueExpr
```

---

## 四、架构层面的优势

### ✅ 非常好的设计

#### 1. 分层清晰
```
User DSL → Query Types → AST → Dialect → SQL → Executor → Codec → Result
```
每层职责明确，依赖单向。

#### 2. 类型状态机
不同 Query 类型编码不同的状态，防止无效操作：
```scala
MappedQuery  // 不能 filter（列已改变）
FilteredQuery // 不能再次 filter（避免复杂性）
```

#### 3. Aggregatable 类型类
统一处理 TableQuery/FilteredQuery/GroupedQuery 的聚合，减少代码重复。

#### 4. 编译时安全
- 字段名在编译时检查
- 类型推断准确
- 无运行时反射

---

## 五、具体改进建议

### 🔴 Critical - 必须修复

#### 1. 添加 JOIN 支持
- **优先级**：P0（核心功能）
- **工作量**：大（需要设计 DSL、修改宏、添加测试）
- **建议方案**：
  ```scala
  // 方案 A：类型安全但复杂
  query[User]
    .join(query[Order])
    .on((u, o) => u.id == o.userId)

  // 方案 B：简单但类型安全性弱
  query[User]
    .join[Order]("orders", "user_id = orders.user_id")
  ```

#### 2. 添加文档
- **优先级**：P0（用户无法使用）
- **工作量**：中
- **内容**：
  - 用户指南（覆盖 80% 用例）
  - API 参考（所有 Query 类型的方法）
  - 扩展指南（如何添加类型、SQL 语法、数据库）

#### 3. 添加 raw SQL 逃生舱口
- **优先级**：P0（用户被困死）
- **工作量**：小
- **方案**：
  ```scala
  Query.raw[User]("SELECT * FROM users WHERE age > ?", List(18))
  Query.fromAST[User](SelectStmt(...))
  ```

### 🟡 High - 应该修复

#### 4. 添加子查询支持
- **优先级**：P1
- **工作量**：中
- **方案**：允许 `AggregateQuery` 作为 `ValueExpr` 使用

#### 5. 丰富表达式支持
- **优先级**：P1
- **工作量**：中
- **功能**：
  - CASE WHEN
  - 字符串操作（LIKE, CONCAT, SUBSTRING）
  - 数学函数（ABS, ROUND, CEIL, FLOOR）
  - 日期函数（NOW, DATE_ADD, DATE_DIFF）

#### 6. 改进错误信息
- **优先级**：P1
- **工作量**：小
- **方案**：为宏添加自定义错误信息，指导用户正确使用

### 🟢 Medium - 考虑添加

#### 7. 添加 UNION/INTERSECT/EXCEPT
- **优先级**：P2
- **工作量**：中

#### 8. 支持 CTE (Common Table Expression)
- **优先级**：P2
- **工作量**：大

#### 9. 添加批量操作优化
- **优先级**：P2
- **工作量**：中
- **功能**：
  ```scala
  query[User].insertAll(largeList)  // 当前每次插入单行
  // 优化：批量插入，减少网络往返
  ```

---

## 六、可扩展性改进路线图

### Phase 1: 文档优先 (1-2周)
- [ ] 编写用户指南
- [ ] 编写 API 参考
- [ ] 编写扩展指南（包含 3 个完整示例）

### Phase 2: 核心功能补全 (4-6周)
- [ ] JOIN 支持
- [ ] 子查询支持
- [ ] 添加 raw SQL API

### Phase 3: 表达式丰富 (2-3周)
- [ ] CASE WHEN
- [ ] 字符串操作
- [ ] 数学函数
- [ ] 日期函数

### Phase 4: 高级功能 (按需)
- [ ] UNION/INTERSECT/EXCEPT
- [ ] CTE 支持
- [ ] 窗口函数
- [ ] 自定义操作符插件机制

---

## 七、结论

### 总体评价

Sorm 的**架构设计非常优秀**，分层清晰，类型安全性强，编译时检查做得很好。但从用户角度看，**通用性和扩展性是主要短板**：

✅ **做得好的**：
- 类型状态机设计
- Codec 扩展机制
- 分层架构
- 编译时安全

❌ **需要改进的**：
- 缺少 JOIN（致命）
- 缺少子查询
- 缺少文档（严重）
- 缺少 raw SQL 逃生舱口（严重）
- 扩展路径不清晰

### 优先级建议

1. **立即做**：编写文档、添加 raw SQL API
2. **短期内**：添加 JOIN 支持
3. **中期**：丰富表达式支持、添加子查询
4. **长期**：高级功能（CTE、窗口函数等）

### 建议的接口最小公倍数

为了让 DSL 能够"以最少的类型和接口完成 SQL 支持的所有操作"，建议：

#### 核心接口（必须有）
```scala
// 1. 基础查询
query[T]
  .filter(predicate)
  .map(projection)
  .sortBy(field)
  .take(n).drop(m)
  .distinct
  .groupBy(key)
  .execute

// 2. JOIN（核心）
query[T]
  .join(query[U]).on((t, u) => condition)
  .leftJoin(query[V]).on((t, u, v) => condition)

// 3. 子查询
query[T].filter(t => t.field > subquery.scalar)
query[T].filter(t => subquery.contains(t.field))

// 4. 聚合
query[T].count / sum / avg / min / max
query[T].groupBy(key).count

// 5. CRUD
query[T].insert(value).execute
query[T].insertAll(values).execute
query[T].filter(...).update(f).execute
query[T].filter(...).delete.execute

// 6. 逃生舱口
Query.raw[T](sql, params)
Query.fromAST[T](stmt)
```

#### 类型扩展接口（清晰的扩展点）
```scala
// 1. 新数据类型
given Decoder[MyType] = ...
given Encoder[MyType] = ...

// 2. 新数据库
object MyDialect extends Dialect { ... }

// 3. 自定义操作符（如果支持）
extension (s: String) {
  def ilike(pattern: String): Boolean = ???  // 宏展开
}
```

---

## 八、参考资料

### 对比其他 ORM

| 功能 | Sorm | Quill | Doobie | Slick |
|------|------|-------|--------|-------|
| JOIN | ❌ | ✅ | ✅ | ✅ |
| 子查询 | ❌ | ✅ | ✅ | ✅ |
| Raw SQL | ❌ | ✅ | ✅ | ✅ |
| 类型安全 | ✅ | ✅ | ⚠️ | ✅ |
| 编译时检查 | ✅ | ✅ | ❌ | ✅ |
| 学习曲线 | 低 | 中 | 低 | 高 |

**建议**：参考 Quill 的 JOIN API 设计。

---

**审查人员**: Claude Sonnet 4.5
**完成日期**: 2025-12-10
