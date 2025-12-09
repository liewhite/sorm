# Sorm 架构设计文档

## 概览

Sorm (Scala ORM) 是一个类型安全的 Scala 数据库访问库，使用宏和类型类实现编译时安全的 SQL 查询构建。

## 核心设计原则

1. **类型安全**：在编译时捕获 SQL 错误
2. **零运行时反射**：所有元信息在编译时提取
3. **可组合**：查询操作可以链式组合
4. **数据库无关**：通过 Dialect 支持多数据库

## 架构分层

```
┌─────────────────────────────────────────────────────┐
│                   User DSL                          │
│  query[User].filter(_.age > 18).sortBy(_.name)    │
└────────────┬────────────────────────────────────────┘
             │ 宏展开
             ▼
┌─────────────────────────────────────────────────────┐
│                 Query Types                         │
│  TableQuery → FilteredQuery → SortedQuery          │
└────────────┬────────────────────────────────────────┘
             │ toStmt
             ▼
┌─────────────────────────────────────────────────────┐
│                   AST Layer                         │
│  SelectStmt, InsertStmt, ValueExpr, etc.           │
└────────────┬────────────────────────────────────────┘
             │ render
             ▼
┌─────────────────────────────────────────────────────┐
│                 Dialect Layer                       │
│  H2Dialect, PostgresDialect (future), etc.         │
└────────────┬────────────────────────────────────────┘
             │ SQL String + Params
             ▼
┌─────────────────────────────────────────────────────┐
│              Query Executor                         │
│  JDBC execution, parameter binding, result decoding │
└────────────┬────────────────────────────────────────┘
             │ ResultSet
             ▼
┌─────────────────────────────────────────────────────┐
│                 Codec Layer                         │
│  Decoder[T]: ResultSet → T                         │
│  Encoder[T]: T → JDBC params                       │
└─────────────────────────────────────────────────────┘
```

## 模块说明

### 1. AST (sorm.ast)

**职责**：定义 SQL 语法树的数据结构

**核心类型**：
- `Statement`: SQL 语句基类 (SelectStmt, InsertStmt, UpdateStmt, DeleteStmt, CreateTableStmt)
- `ValueExpr`: 值表达式 (ColumnRef, Literal, BinaryOp, AggregateExpr)
- `SelectColumn`, `FromClause`, `OrderByClause`: SELECT 相关组件

**设计亮点**：
- 纯数据结构，无业务逻辑
- 使用 ADT (Algebraic Data Type) 确保类型安全
- 支持复杂 SQL 构造（子查询、JOIN、CASE WHEN）

### 2. Dialect (sorm.dialect)

**职责**：将 AST 渲染为特定数据库的 SQL 字符串

**核心接口**：
```scala
trait Dialect {
  def name: String
  def supportedFeatures: Set[Feature]
  def render(stmt: Statement): RenderedSQL
  def renderSelect(stmt: SelectStmt): RenderedSQL
  // ...
}
```

**设计亮点**：
- 每个数据库实现自己的 Dialect
- `Feature` 枚举声明方言支持的特性 (RETURNING, LimitOffset, etc.)
- `RenderedSQL` 包含 SQL 字符串和参数列表，防止 SQL 注入

**已实现方言**：
- H2Dialect (测试用)
- 未来可扩展：PostgresDialect, MySQLDialect, etc.

### 3. Codec (sorm.codec)

**职责**：Scala 类型与 JDBC 类型的双向转换

**核心接口**：
```scala
trait Decoder[T] {
  def decode(rs: ResultSet, index: Int): T
  def arity: Int  // 消费的列数
}

trait Encoder[T] {
  def toParam(value: T): Any
}
```

**设计亮点**：
- 基于宏的自动派生：`case class` 自动生成 Decoder
- `arity` 机制支持 Tuple 和嵌套类型
- Option 处理：null 映射为 None
- 类型类实例：`given Decoder[Int]`, `given Decoder[String]`, etc.

### 4. Query (sorm.query)

**职责**：类型安全的查询构建器

**查询类型层次**：
```
Executable[T] (trait)
  ├── TableQuery[T]         - query[User]
  ├── FilteredQuery[T]      - .filter(_.age > 18)
  ├── MappedQuery[R]        - .map(_.name)
  ├── SortedQuery[T]        - .sortBy(_.id)
  ├── LimitedQuery[T]       - .take(10)
  └── DistinctQuery[T]      - .distinct

AggregateQuery[R]          - .count, .sum, etc.
GroupedQuery[T, K]         - .groupBy(_.dept)
GroupedAggregateQuery[R]   - groupBy(...).count
```

**设计亮点**：
- 类型状态机：不同查询类型支持不同操作
- Executable trait 提供统一的执行接口
- 宏生成：filter, map, sortBy 等通过宏实现
- 延迟执行：构建时只生成 AST，execute 时才执行

### 5. Query Executor (sorm.query.QueryExecutor)

**职责**：执行 SQL 并处理 JDBC 交互

**核心方法**：
```scala
object QueryExecutor {
  def executeSelect[T](stmt: SelectStmt, decoder: Decoder[T]): ZIO[DbContext, SQLException, List[T]]
  def executeAggregate[R](stmt: SelectStmt, decoder: Decoder[R]): ZIO[DbContext, SQLException, R]
  def executeInsert(stmt: InsertStmt): ZIO[DbContext, SQLException, Long]
  def executeUpdate(stmt: UpdateStmt): ZIO[DbContext, SQLException, Long]
  def executeDelete(stmt: DeleteStmt): ZIO[DbContext, SQLException, Long]
}
```

**设计亮点**：
- 统一的 SQL 执行逻辑，避免重复代码
- 自动参数绑定，防止 SQL 注入
- 资源安全：PreparedStatement 和 ResultSet 自动关闭
- 支持 RETURNING 子句（INSERT/UPDATE 返回生成的键）

### 6. Macro (sorm.macro)

**职责**：编译时代码生成

**核心宏**：
- `QueryStepMacro`: query[T], filter, map, sortBy, groupBy
- `AggregateMacro`: count, sum, avg, min, max
- `LiftMacro`: lift(value), liftQuery(values)

**宏设计原则**：
- **宏只负责元信息提取**：字段名、类型、条件解析
- **运行时逻辑在普通代码**：AggregateBuilder, QueryExecutor
- **避免宏膨胀**：提取公共辅助方法 (MacroHelpers, buildFieldAggregate)

### 7. Type Class 抽象

#### Aggregatable

统一处理不同查询类型的聚合操作：

```scala
trait Aggregatable[Q] {
  type Source
  type AggResult[_]

  def tableName(q: Q): String
  def whereCondition(q: Q): Option[ValueExpr]
  def groupByInfo(q: Q): Option[GroupByInfo]
  def buildResult[R](q: Q, stmt: SelectStmt, decoder: Decoder[R]): AggResult[R]
}
```

**实现**：
- `TableQuery[T]` → `AggregateQuery[R]`
- `FilteredQuery[T]` → `AggregateQuery[R]`
- `GroupedQuery[T, K]` → `GroupedAggregateQuery[(K, R)]`

**优势**：
- 宏实现统一：所有聚合操作都调用 `AggregateBuilder.xxx(query, fieldName)`
- 运行时逻辑复用：避免为每种查询类型重复编写聚合逻辑
- 类型安全：依赖类型 `AggResult[_]` 自动推导正确的返回类型

## 数据流示例

### 查询流程

```scala
// 1. User DSL
query[User]
  .filter(_.age > 18)
  .sortBy(_.name)
  .take(10)
  .execute

// 2. 宏展开 (编译时)
TableQuery[User]("users", List("id", "name", "age"), summon[Decoder[User]])
  .filter(...) // 宏 → FilteredQuery
  .sortBy(...) // 宏 → SortedQuery
  .take(10)    // 方法 → LimitedQuery

// 3. AST 生成
SelectStmt(
  columns = List(ExprColumn(ColumnRef("id")), ...),
  from = TableRef("users"),
  where = Some(BinaryOp(ColumnRef("age"), BinaryOperator.Gt, Literal(18))),
  orderBy = List(OrderByClause(ColumnRef("name"), SortDirection.Asc)),
  limit = Some(10)
)

// 4. Dialect 渲染
H2Dialect.render(stmt) →
RenderedSQL(
  sql = """SELECT "id", "name", "age" FROM "users" WHERE "age" > ? ORDER BY "name" ASC LIMIT 10""",
  params = List(18)
)

// 5. JDBC 执行
QueryExecutor.executeSelect(stmt, decoder) →
  - prepareStatement(sql)
  - setParameters(ps, params)
  - ps.executeQuery()
  - decoder.decode(rs, 0) for each row

// 6. 返回结果
ZIO[DbContext, SQLException, List[User]]
```

### 聚合查询流程

```scala
// 1. User DSL
query[User].groupBy(_.department).count.execute

// 2. 宏展开
TableQuery[User](...)
  .groupBy(...) // 宏 → GroupedQuery[User, String]
  .count        // 方法 → GroupedAggregateQuery[(String, Long)]

// 3. Type Class 路由
AggregateBuilder.count(GroupedQuery[User, String])
  → Aggregatable[GroupedQuery[User, String]].buildResult(...)
  → GroupedAggregateQuery[(String, Long)]

// 4. AST 生成
SelectStmt(
  columns = List(
    ExprColumn(ColumnRef("department")),
    ExprColumn(Count(), Some("cnt"))
  ),
  from = TableRef("users"),
  groupBy = List(ColumnRef("department"))
)

// 5. 执行返回
ZIO[DbContext, SQLException, List[(String, Long)]]
```

## 设计优势总结

1. **编译时安全**：所有 SQL 错误在编译时捕获
2. **零运行时开销**：宏生成代码等价于手写代码
3. **可扩展**：新数据库只需实现 Dialect trait
4. **可测试**：AST 层独立于 JDBC，易于单元测试
5. **类型驱动**：Type Class 实现多态，避免代码重复
6. **资源安全**：ZIO 自动管理连接、事务、资源释放

## 未来扩展方向

1. **更多方言支持**：PostgresDialect, MySQLDialect, SQLiteDialect
2. **JOIN 支持**：类型安全的表关联
3. **子查询**：嵌套查询构建器
4. **事务组合子**：高阶事务操作
5. **查询优化**：查询计划分析和优化建议
6. **代码生成**：从数据库 schema 生成 case class
