# Sorm - Scala ORM

Scala 的类型安全数据库访问库，使用宏和类型类实现编译时安全的 SQL 查询构建。

## 特性

- ✅ **编译时类型安全**：所有 SQL 错误在编译时捕获
- ✅ **零运行时反射**：宏在编译时提取元信息
- ✅ **可组合查询**：链式查询构建器
- ✅ **数据库无关**：通过 Dialect 支持多数据库
- ✅ **ZIO 集成**：使用 ZIO 管理副作用和资源
- ✅ **Schema 迁移**：内置 schema 差异检测和迁移

## 快速开始

### 定义模型

```scala
import sorm.*

case class User(
  id: Long,
  name: String,
  age: Int,
  department: String
)
```

### 基本查询

```scala
import sorm.*
import zio.*

// SELECT * FROM users
query[User].execute

// SELECT * FROM users WHERE age > 18
query[User].filter(_.age > 18).execute

// SELECT name FROM users WHERE age > 18 ORDER BY name LIMIT 10
query[User]
  .filter(_.age > 18)
  .map(_.name)
  .sortBy(_.name)
  .take(10)
  .execute
```

### 聚合查询

```scala
// COUNT
query[User].count.execute
// ZIO[DbContext, SQLException, Long]

// SUM, AVG
query[User].sum(_.age).execute
// ZIO[DbContext, SQLException, Option[BigDecimal]]

// MIN, MAX
query[User].min(_.age).execute
// ZIO[DbContext, SQLException, Option[Int]]

// GROUP BY
query[User]
  .groupBy(_.department)
  .count
  .execute
// ZIO[DbContext, SQLException, List[(String, Long)]]
```

### 插入、更新、删除

```scala
// INSERT
query[User]
  .insert(User(0, "Alice", 25, "Engineering"))
  .execute

// BATCH INSERT
query[User]
  .insertAll(List(
    User(0, "Bob", 30, "Sales"),
    User(0, "Carol", 28, "Marketing")
  ))
  .execute

// UPDATE
query[User]
  .filter(_.id === lift(1))
  .update(u => u.copy(age = 26))
  .execute

// DELETE
query[User]
  .filter(_.age < lift(18))
  .delete
  .execute
```

### 数据库上下文

```scala
import sorm.*
import zio.*

// 配置连接池
val poolConfig = PoolConfig(
  url = "jdbc:h2:mem:testdb",
  user = "sa",
  password = "",
  maxPoolSize = 10
)

val pool = ConnectionPool.make(poolConfig)

// 创建 DbContext
val ctx = DbContext.make(pool, H2Dialect)

// 执行查询
val program = query[User].execute

// 运行
Unsafe.unsafe { implicit unsafe =>
  Runtime.default.unsafe.run(
    program.provide(ctx)
  )
}
```

### Schema 迁移

```scala
import sorm.schema.*

// 自动生成 CREATE TABLE DDL
val ddl = query[User].createTableDDL

// 执行 DDL
query[User].executeDDL.provide(ctx)

// Schema 差异检测
val schemaDiff = Migrator.diff[User]
  .provide(ctx)

// 应用迁移
Migrator.migrate[User]
  .provide(ctx)
```

## 项目结构

```
sorm/
├── src/main/scala/sorm/
│   ├── ast/              # SQL AST 定义
│   ├── dialect/          # 数据库方言
│   ├── codec/            # 编码/解码器
│   ├── query/            # 查询构建器
│   ├── action/           # DML 操作
│   ├── schema/           # Schema 迁移
│   ├── connection/       # 连接管理
│   ├── macro/            # 编译时宏
│   └── package.scala     # 用户 DSL
├── src/test/scala/       # 测试
└── docs/                 # 文档
    ├── architecture.md   # 架构设计
    └── refactoring-*.md  # 重构记录
```

## 架构设计

详见 [架构文档](docs/architecture.md)。

核心设计：

```
User DSL → Query Types → AST → Dialect → SQL → Executor → Codec → Result
```

- **AST 层**：纯数据结构，表示 SQL 语法树
- **Dialect 层**：AST → SQL 渲染，支持多数据库
- **Codec 层**：Scala 类型 ↔ JDBC 类型
- **Query 层**：类型安全的查询构建器
- **Macro 层**：编译时代码生成

## 构建和测试

```bash
# 编译
sbt compile

# 运行测试
sbt test

# 生成文档
sbt doc

# REPL
sbt console
```

## 支持的数据库

- ✅ H2 (完全支持)
- 🚧 PostgreSQL (计划中)
- 🚧 MySQL (计划中)

## 依赖

- Scala 3.x
- ZIO 2.x
- JDBC Driver

## 贡献

欢迎贡献！请查看 [架构文档](docs/architecture.md) 了解项目设计。

## 许可证

MIT License

## 参考资料

- [Scala 3 Macros](https://docs.scala-lang.org/scala3/guides/macros/)
- [ZIO](https://zio.dev/)
- [Type Classes in Scala](https://docs.scala-lang.org/tour/type-classes.html)
