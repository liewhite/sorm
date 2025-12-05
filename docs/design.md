# zio-jooq 设计文档

## 1. 项目愿景

一个轻量级的 Scala 3 编译时 SQL DSL，直接翻译到 jOOQ，返回 ZIO effect。

**核心理念：**
- 用户只写 Scala，不接触 jOOQ 或 SQL
- 编译期完成所有翻译，运行时零开销
- jOOQ 完全透明，只作为后端执行引擎
- 简洁的架构，无历史包袱

---

## 2. 用户视角

```scala
import zio.jooq.*
import zio.jooq.dsl.*

// ========== 创建 Query Builder（一次定义，全局使用）==========
object db {
  val query = Query.postgres  // 或 Query(SQLDialect.POSTGRES)
}
import db.query

// 定义实体
@table("users")
case class User(
  @column("user_id") id: Long,
  @column("user_name") name: String,
  age: Int,                              // 默认映射到 "age"
  email: Option[String]
)

// ========== 查询即对象，编译期生成 jOOQ wrapper ==========

// 查询 - 编译期转换为 JooqQuery[User]
val q = query[User].filter(_.age > 18)

// 执行查询 - 只需 provide DataSource
val users: ZIO[DataSource, SQLException, List[User]] = q.execute

// 打印 SQL - 纯函数，无需任何参数
val sql: String = q.sql
// => "SELECT user_id, user_name, age, email FROM users WHERE age > 18"

// 带参数查询
val minAge = 18
val adults = query[User].filter(_.age > lift(minAge)).execute

// 投影
val names: ZIO[DataSource, SQLException, List[String]] =
  query[User].filter(_.age > 18).map(_.name).execute

// ========== 写操作 ==========

// 插入
val newUser = User(0, "Alice", 25, Some("alice@example.com"))
val insertedId: ZIO[DataSource, SQLException, Long] =
  query[User].insert(lift(newUser)).returningGenerated(_.id).execute

// 更新
val updated: ZIO[DataSource, SQLException, Long] =
  query[User].filter(_.id == lift(1L)).update(_.age -> lift(26)).execute

// 删除
val deleted: ZIO[DataSource, SQLException, Long] =
  query[User].filter(_.age < 18).delete.execute

// ========== 多数据库支持 ==========

val pg = Query.postgres
val mysql = Query.mysql

pg[User].filter(_.age > 18).sql     // PostgreSQL 语法
mysql[User].filter(_.age > 18).sql  // MySQL 语法

// ========== 运行 ==========

val program = for {
  users <- query[User].filter(_.age > 18).execute
  _     <- ZIO.foreach(users)(u => Console.printLine(u.name))
} yield ()

program.provide(DataSourceLayer.fromConfig("db"))
```

---

## 3. 系统架构

### 3.1 核心理念：查询即对象

```scala
// Query Builder - 携带方言配置
val query = Query.postgres

// 编译前
query[User].filter(_.age > 18)

// 编译后 - 生成一个类型安全的 Wrapper
JooqQuery[User](
  queryBuilder = (dsl) => dsl.selectFrom(table("users")).where(field("age").gt(18)),
  decoder = ...,
  dialect = query.dialect  // 从 builder 传入
)

// Wrapper 提供方法（无需额外参数）
wrapper.sql       // 纯函数，返回 SQL 字符串
wrapper.execute   // ZIO effect，只需 DataSource
```

### 3.2 架构图

```
┌─────────────────────────────────────────────────────────────────────────┐
│                         Query Builder                                   │
│                                                                         │
│   val query = Query.postgres   // 携带方言配置                           │
│                                                                         │
└─────────────────────────────────────────────────────────────────────────┘
                                    │
                                    ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                           用户代码                                       │
│                                                                         │
│   query[User].filter(_.age > 18).map(u => (u.name, u.age))              │
│                                                                         │
└─────────────────────────────────────────────────────────────────────────┘
                                    │
                                    │ 编译期宏展开
                                    ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                         Macro 翻译层                                     │
│                                                                         │
│   ┌─────────────┐    ┌─────────────┐    ┌─────────────┐                │
│   │  Annotation │    │   Parser    │    │   Decoder   │                │
│   │   Reader    │    │ Scala→jOOQ  │    │   Summon    │                │
│   └─────────────┘    └─────────────┘    └─────────────┘                │
│          │                  │                  │                        │
│          └──────────────────┼──────────────────┘                        │
│                             ▼                                           │
│                  ┌───────────────────┐                                  │
│                  │  生成 JooqQuery   │                                  │
│                  │  + query.dialect  │                                  │
│                  └───────────────────┘                                  │
│                                                                         │
└─────────────────────────────────────────────────────────────────────────┘
                                    │
                                    │ 编译产物
                                    ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                    JooqQuery[(String, Int)] Wrapper                     │
│  ┌───────────────────────────────────────────────────────────────────┐  │
│  │  queryBuilder: DSLContext => ResultQuery[Record]                  │  │
│  │  decoder: (Record, Int) => (String, Int)                          │  │
│  │  dialect: SQLDialect   // 从 Query builder 传入                    │  │
│  ├───────────────────────────────────────────────────────────────────┤  │
│  │  .sql: String                   // 纯函数，无参数                   │  │
│  │  .execute: ZIO[DataSource, ...] // 只需 DataSource                 │  │
│  └───────────────────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────────────────┘
                                    │
                        ┌───────────┴───────────┐
                        │                       │
                        ▼                       ▼
                   .sql (纯函数)           .execute (ZIO)
                        │                       │
                        ▼                       ▼
        "SELECT user_name, age           ZIO[DataSource, SQLException,
         FROM users                          List[(String, Int)]]
         WHERE age > 18"
```

---

## 4. 核心模块

### 4.1 模块划分

```
zio-jooq/
├── core/                          # 核心模块
│   ├── annotation/                # 注解定义
│   │   └── Annotations.scala      # @table, @column, @pk, @index
│   ├── dsl/                       # DSL 定义
│   │   ├── Query.scala            # query[T], filter, map, join...
│   │   ├── Action.scala           # insert, update, delete
│   │   └── Quoted.scala           # Quoted[T] 容器
│   ├── codec/                     # 编解码
│   │   ├── Encoder.scala          # Scala → jOOQ 参数
│   │   └── Decoder.scala          # jOOQ Record → Scala
│   ├── macro/                     # 宏实现
│   │   ├── QueryMacro.scala       # query 表达式解析
│   │   ├── LiftMacro.scala        # lift 处理
│   │   └── SchemaReader.scala     # 读取 case class 结构和注解
│   └── context/                   # 执行上下文
│       └── ZioJooqContext.scala   # run, translate 方法
│
└── schema/                        # Schema 迁移模块（独立）
    ├── SchemaDiff.scala
    └── Migrator.scala
```

### 4.2 依赖关系

```
           ┌──────────┐
           │ core     │
           └──────────┘
                │
        ┌───────┴───────┐
        ▼               ▼
┌──────────────┐  ┌──────────────┐
│ schema       │  │ (用户项目)   │
│ (可选)       │  │              │
└──────────────┘  └──────────────┘
```

---

## 5. Annotation 模块

### 5.1 设计目标

通过注解提供元数据，用于：
1. **名称映射** - Scala 字段名 ↔ 数据库列名
2. **Schema 信息** - 主键、索引（用于迁移）

### 5.2 注解定义

```scala
package zio.jooq.annotation

import scala.annotation.StaticAnnotation

/** 表名映射 */
case class table(name: String) extends StaticAnnotation

/** 列名映射 */
case class column(name: String) extends StaticAnnotation

/** 主键标记（用于 schema 迁移） */
case class pk() extends StaticAnnotation

/** 索引定义（用于 schema 迁移） */
case class index(name: String = "", unique: Boolean = false) extends StaticAnnotation

/** 自增标记 */
case class autoIncrement() extends StaticAnnotation
```

### 5.3 使用示例

```scala
@table("t_orders")
case class Order(
  @pk @autoIncrement
  @column("order_id")
  id: Long,

  @index("idx_user_id")
  @column("user_id")
  userId: Long,

  @index("idx_created", unique = false)
  createdAt: LocalDateTime,

  amount: BigDecimal    // 默认映射到 "amount"
)
```

### 5.4 编译期读取注解

```scala
object SchemaReader {

  /** 编译期读取 case class 的 schema 信息 */
  inline def readSchema[T]: TableSchema = ${ readSchemaImpl[T] }

  private def readSchemaImpl[T: Type](using Quotes): Expr[TableSchema] = {
    import quotes.reflect.*

    val sym = TypeRepr.of[T].typeSymbol

    // 读取 @table 注解
    val tableName = sym.annotations.collectFirst {
      case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
        if tpt.tpe =:= TypeRepr.of[table] => name
    }.getOrElse(sym.name)  // 默认使用类名

    // 读取字段和 @column 注解
    val columns = sym.caseFields.map { field =>
      val colName = field.annotations.collectFirst {
        case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
          if tpt.tpe =:= TypeRepr.of[column] => name
      }.getOrElse(field.name)  // 默认使用字段名

      val isPk = field.annotations.exists(_.tpe =:= TypeRepr.of[pk])
      val isAutoInc = field.annotations.exists(_.tpe =:= TypeRepr.of[autoIncrement])

      ColumnInfo(field.name, colName, isPk, isAutoInc)
    }

    '{ TableSchema(${ Expr(tableName) }, ${ Expr.ofList(columns.map(_.toExpr)) }) }
  }
}
```

---

## 6. DSL 模块

### 6.1 设计原则

- DSL 方法在编译期被宏展开
- 最终产物是 `JooqQuery[T]` / `JooqAction` Wrapper
- Wrapper 是一等公民，可以赋值、传递、组合
- **Query Builder 携带方言配置**

### 6.2 Query Builder

```scala
package zio.jooq

import org.jooq.SQLDialect

/** Query Builder - 携带方言配置，作为查询入口 */
class Query(val dialect: SQLDialect) {

  /** 查询入口 - 编译期展开为 JooqQuery[T] */
  inline def apply[T]: JooqQuery[T] = ${ QueryMacro.queryImpl[T]('this) }
}

object Query {
  def apply(dialect: SQLDialect): Query = new Query(dialect)

  // 预定义常用方言
  val postgres: Query = Query(SQLDialect.POSTGRES)
  val mysql: Query = Query(SQLDialect.MYSQL)
  val h2: Query = Query(SQLDialect.H2)
  val sqlite: Query = Query(SQLDialect.SQLITE)
  val oracle: Query = Query(SQLDialect.ORACLE)
  val sqlserver: Query = Query(SQLDialect.SQLSERVER)
}
```

### 6.3 DSL 方法签名

```scala
package zio.jooq.dsl

import zio.jooq.{JooqQuery, JooqAction, JooqActionReturning}

// ========== 查询操作（链式调用） ==========

extension [T](inline q: JooqQuery[T]) {

  /** 过滤 */
  inline def filter(inline p: T => Boolean): JooqQuery[T] =
    ${ QueryMacro.filterImpl[T]('q, 'p) }

  /** 投影 */
  inline def map[R](inline f: T => R): JooqQuery[R] =
    ${ QueryMacro.mapImpl[T, R]('q, 'f) }

  /** 扁平映射 (用于 JOIN) */
  inline def flatMap[R](inline f: T => JooqQuery[R]): JooqQuery[R] =
    ${ QueryMacro.flatMapImpl[T, R]('q, 'f) }

  /** 排序 */
  inline def sortBy[R](inline f: T => R): JooqQuery[T] =
    ${ QueryMacro.sortByImpl[T, R]('q, 'f) }

  /** 限制数量 */
  inline def take(inline n: Int): JooqQuery[T] =
    ${ QueryMacro.takeImpl[T]('q, 'n) }

  /** 跳过数量 */
  inline def drop(inline n: Int): JooqQuery[T] =
    ${ QueryMacro.dropImpl[T]('q, 'n) }

  /** 去重 */
  inline def distinct: JooqQuery[T] =
    ${ QueryMacro.distinctImpl[T]('q) }

  // ========== 写操作 ==========

  /** 插入 */
  inline def insert(inline value: T): JooqAction[T] =
    ${ ActionMacro.insertImpl[T]('q, 'value) }

  /** 更新 */
  inline def update(inline assignments: (T => Any)*): JooqAction[T] =
    ${ ActionMacro.updateImpl[T]('q, 'assignments) }

  /** 删除 */
  inline def delete: JooqAction[T] =
    ${ ActionMacro.deleteImpl[T]('q) }
}

// ========== 返回值操作 ==========

extension [T](inline a: JooqAction[T]) {
  /** 返回自增 ID */
  inline def returningGenerated[R](inline f: T => R): JooqActionReturning[R] =
    ${ ActionMacro.returningImpl[T, R]('a, 'f) }
}

// ========== 参数绑定 ==========

/** 绑定运行时值到查询 */
inline def lift[T](inline value: T): T = ${ LiftMacro.liftImpl[T]('value) }

/** 绑定集合到查询 (用于 IN 子句) */
inline def liftQuery[T](inline values: Iterable[T]): Iterable[T] =
  ${ LiftMacro.liftQueryImpl[T]('values) }
```

### 6.4 类型流转示例

```scala
// 创建 Query Builder
val query = Query.postgres

// 1. query[User] 返回 JooqQuery[User]
val q1: JooqQuery[User] = query[User]

// 2. filter 返回新的 JooqQuery[User]
val q2: JooqQuery[User] = q1.filter(_.age > 18)

// 3. map 改变返回类型
val q3: JooqQuery[(String, Int)] = q2.map(u => (u.name, u.age))

// 4. 最终调用 execute 或 sql（无需任何参数）
val sql: String = q3.sql
val result: ZIO[DataSource, SQLException, List[(String, Int)]] = q3.execute

// 使用不同方言
val mysql = Query.mysql
val mysqlSql: String = mysql[User].filter(_.age > 18).sql
```

---

## 7. Encoder / Decoder 模块

### 7.1 设计目标

| 组件 | 作用 | 时机 |
|------|------|------|
| **Encoder** | Scala 值 → jOOQ 可接受的参数 | 编译期 summon，运行时使用 |
| **Decoder** | jOOQ Record → Scala 类型 | 编译期 summon/生成，运行时使用 |

### 7.2 Encoder 设计

```scala
package zio.jooq.codec

/** 将 Scala 值编码为 jOOQ 可用的值 */
trait Encoder[T] {
  def encode(value: T): Any
}

object Encoder {
  // 基础类型 - 直接透传给 jOOQ
  given Encoder[Int] = v => v
  given Encoder[Long] = v => v
  given Encoder[String] = v => v
  given Encoder[Boolean] = v => v
  given Encoder[BigDecimal] = v => v.bigDecimal
  given Encoder[LocalDate] = v => v
  given Encoder[LocalDateTime] = v => v
  // ... 其他基础类型

  // Option 处理
  given [T](using enc: Encoder[T]): Encoder[Option[T]] = {
    case Some(v) => enc.encode(v)
    case None => null
  }

  // Case class - 用于 insert/update
  inline given [T <: Product]: Encoder[T] = ${ EncoderMacro.deriveCaseClass[T] }
}
```

### 7.3 Decoder 设计

```scala
package zio.jooq.codec

import org.jooq.Record

/** 从 jOOQ Record 解码为 Scala 类型 */
trait Decoder[T] {
  def decode(record: Record, index: Int): T
}

object Decoder {
  // 基础类型
  given Decoder[Int] = (r, i) => r.get(i, classOf[java.lang.Integer])
  given Decoder[Long] = (r, i) => r.get(i, classOf[java.lang.Long])
  given Decoder[String] = (r, i) => r.get(i, classOf[String])
  given Decoder[Boolean] = (r, i) => r.get(i, classOf[java.lang.Boolean])
  given Decoder[BigDecimal] = (r, i) => BigDecimal(r.get(i, classOf[java.math.BigDecimal]))
  given Decoder[LocalDate] = (r, i) => r.get(i, classOf[LocalDate])
  given Decoder[LocalDateTime] = (r, i) => r.get(i, classOf[LocalDateTime])
  // ... 其他基础类型

  // Option 处理
  given [T](using dec: Decoder[T]): Decoder[Option[T]] = (r, i) =>
    Option(r.getValue(i)).map(_ => dec.decode(r, i))

  // Case class - 编译期生成
  inline given [T <: Product]: Decoder[T] = ${ DecoderMacro.deriveCaseClass[T] }
}
```

### 7.4 Case Class Decoder 生成示例

```scala
// 对于 case class User(id: Long, name: String, age: Int)
// 宏生成:
new Decoder[User] {
  def decode(record: Record, startIndex: Int): User = {
    User(
      summon[Decoder[Long]].decode(record, startIndex + 0),
      summon[Decoder[String]].decode(record, startIndex + 1),
      summon[Decoder[Int]].decode(record, startIndex + 2)
    )
  }
}
```

---

## 8. Macro 翻译层

### 8.1 翻译策略

**核心问题：如何在编译期将 Scala 表达式翻译为 jOOQ 代码？**

**方案：直接代码生成**

```scala
// 用户写的
ctx.run(query[User].filter(_.age > 18).map(u => (u.name, u.age)))

// 宏展开后的代码（编译期生成）
ctx.executeQuery(
  { (dsl: DSLContext) =>
    dsl.select(
      DSL.field(DSL.name("user_name")),
      DSL.field(DSL.name("age"))
    )
    .from(DSL.table(DSL.name("users")))
    .where(DSL.field(DSL.name("age")).gt(DSL.inline(18)))
  },
  decoder = (record, idx) => (
    summon[Decoder[String]].decode(record, 0),
    summon[Decoder[Int]].decode(record, 1)
  )
)
```

### 8.2 是否需要 AST？

**选择：轻量级 AST，可选使用**

- 静态查询：直接生成 jOOQ 代码（零运行时开销）
- 调试/打印：生成 AST 用于 `translate()` 方法
- 动态组合：未来可支持运行时 AST 组合

```scala
// 轻量级 AST（可选）
sealed trait QueryAst
case class Select(table: String, columns: List[String]) extends QueryAst
case class Filter(query: QueryAst, condition: ConditionAst) extends QueryAst
case class Map(query: QueryAst, projection: List[String]) extends QueryAst
// ...

sealed trait ConditionAst
case class Gt(field: String, value: Any) extends ConditionAst
case class Eq(field: String, value: Any) extends ConditionAst
case class And(left: ConditionAst, right: ConditionAst) extends ConditionAst
// ...
```

### 8.3 lift 的处理

`lift` 是将运行时值注入到查询中的关键机制。

```scala
// 用户代码
val minAge = 18
ctx.run(query[User].filter(_.age > lift(minAge)))

// 宏展开后
val minAge = 18
ctx.executeQuery(
  { (dsl: DSLContext) =>
    dsl.selectFrom(DSL.table(DSL.name("users")))
       .where(DSL.field(DSL.name("age")).gt(DSL.value(minAge)))  // 运行时绑定
  },
  decoder = ...
)
```

**lift 宏实现要点：**

```scala
object LiftMacro {
  def liftImpl[T: Type](value: Expr[T])(using Quotes): Expr[T] = {
    // 1. 在编译期记录这个 lift 调用的位置
    // 2. 返回原始表达式，但标记为 "lifted"
    // 3. QueryMacro 遇到 lifted 表达式时，生成 DSL.value(xxx) 而非 DSL.inline(xxx)

    // 技术上，可以用 ScalarTag 标记
    '{
      ScalarTag[T](${Expr(java.util.UUID.randomUUID().toString)}, $value)
    }.asExprOf[T]
  }
}
```

### 8.4 关键翻译示例

#### 示例 1：简单查询

```scala
// 输入
query[User]

// 宏分析
// 1. 读取 User 的 @table 注解 → "users"
// 2. 读取 User 的字段和 @column 注解 → [(id, "user_id"), (name, "user_name"), (age, "age")]

// 生成代码
dsl.selectFrom(DSL.table(DSL.name("users")))
```

#### 示例 2：filter

```scala
// 输入
query[User].filter(_.age > 18)

// 宏分析
// 1. 解析 lambda: (u: User) => u.age > 18
// 2. u.age → Property("age") → DSL.field("age")
// 3. > 18 → Gt(field, 18) → field.gt(DSL.inline(18))

// 生成代码
dsl.selectFrom(DSL.table(DSL.name("users")))
   .where(DSL.field(DSL.name("age")).gt(DSL.inline(18)))
```

#### 示例 3：map (投影)

```scala
// 输入
query[User].map(u => (u.name, u.age))

// 宏分析
// 1. 解析 lambda: (u: User) => (u.name, u.age)
// 2. 返回类型是 Tuple2[String, Int]
// 3. 生成 select 字段列表

// 生成代码
dsl.select(
  DSL.field(DSL.name("user_name")),
  DSL.field(DSL.name("age"))
).from(DSL.table(DSL.name("users")))
```

#### 示例 4：lift（运行时值）

```scala
// 输入
val minAge = 18
query[User].filter(_.age > lift(minAge))

// 宏分析
// 1. 识别 lift(minAge) 是运行时值
// 2. 生成 DSL.value(minAge) 而非 DSL.inline(18)

// 生成代码
dsl.selectFrom(DSL.table(DSL.name("users")))
   .where(DSL.field(DSL.name("age")).gt(DSL.value(minAge)))  // 参数化查询
```

#### 示例 5：insert

```scala
// 输入
val user = User(0, "Alice", 25, None)
query[User].insert(lift(user)).returningGenerated(_.id)

// 宏分析
// 1. 读取 User 字段结构
// 2. 对 lift(user) 的每个字段生成 set 调用
// 3. returningGenerated 生成 returning 子句

// 生成代码
dsl.insertInto(DSL.table(DSL.name("users")))
   .set(DSL.field(DSL.name("user_name")), user.name)
   .set(DSL.field(DSL.name("age")), user.age)
   .set(DSL.field(DSL.name("email")), user.email.orNull)
   .returningResult(DSL.field(DSL.name("user_id")))
```

---

## 9. Wrapper 模块（核心）

### 9.1 设计理念

**查询即对象：** 编译期生成的 Wrapper 封装了：
1. jOOQ 查询构建器（惰性函数）
2. 结果解码器（编译期生成）
3. SQL 方言（从 Query Builder 传入）

**方言来源：** 方言从 Query Builder 传入，在编译期注入到 Wrapper 中：
- `val query = Query.postgres` - 创建携带方言的 builder
- `query[User]` - 宏展开时将 `query.dialect` 传入 Wrapper

**两种操作：**
- `.sql` - 纯函数，无参数，返回 SQL 字符串
- `.execute` - ZIO effect，只需 DataSource 环境

### 9.2 Wrapper 类型定义

```scala
package zio.jooq

import org.jooq.{DSLContext, Record, ResultQuery, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import javax.sql.DataSource
import java.sql.SQLException

/** 查询 Wrapper - 编译期生成，携带方言 */
final class JooqQuery[T](
  private val queryBuilder: DSLContext => ResultQuery[Record],
  private val decoder: (Record, Int) => T,
  private val dialect: SQLDialect  // 从 Query Builder 传入
) {

  /** 获取 SQL 字符串 - 纯函数，无需参数 */
  def sql: String = {
    val dsl = DSL.using(dialect)
    queryBuilder(dsl).getSQL
  }

  /** 获取带参数内联的 SQL（用于调试） */
  def sqlWithParams: String = {
    val dsl = DSL.using(dialect)
    queryBuilder(dsl).getSQL(org.jooq.conf.ParamType.INLINED)
  }

  /** 执行查询 - 只需 DataSource */
  def execute: ZIO[DataSource, SQLException, List[T]] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.blocking {
        ZIO.attemptBlocking {
          val conn = ds.getConnection()
          try {
            val dsl = DSL.using(conn, dialect)
            val result = queryBuilder(dsl).fetch()
            result.asScala.toList.zipWithIndex.map { case (r, i) => decoder(r, i) }
          } finally conn.close()
        }
      }.refineToOrDie[SQLException]
    }

  /** 执行并返回单条记录 */
  def executeSingle: ZIO[DataSource, SQLException, T] =
    execute.flatMap {
      case head :: Nil => ZIO.succeed(head)
      case Nil         => ZIO.fail(new SQLException("Expected single result but got none"))
      case results     => ZIO.fail(new SQLException(s"Expected single result but got ${results.size}"))
    }

  /** 执行并返回 Option */
  def executeOption: ZIO[DataSource, SQLException, Option[T]] =
    execute.map(_.headOption)
}

/** 动作 Wrapper (Insert/Update/Delete) */
final class JooqAction[T](
  private val actionBuilder: DSLContext => org.jooq.Query,
  private val dialect: SQLDialect
) {

  def sql: String = {
    val dsl = DSL.using(dialect)
    actionBuilder(dsl).getSQL
  }

  /** 执行动作，返回影响行数 */
  def execute: ZIO[DataSource, SQLException, Long] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.blocking {
        ZIO.attemptBlocking {
          val conn = ds.getConnection()
          try {
            val dsl = DSL.using(conn, dialect)
            actionBuilder(dsl).execute().toLong
          } finally conn.close()
        }
      }.refineToOrDie[SQLException]
    }
}

/** 带返回值的动作 Wrapper */
final class JooqActionReturning[T](
  private val actionBuilder: DSLContext => ResultQuery[Record],
  private val decoder: (Record, Int) => T,
  private val dialect: SQLDialect
) {

  def sql: String = {
    val dsl = DSL.using(dialect)
    actionBuilder(dsl).getSQL
  }

  def execute: ZIO[DataSource, SQLException, T] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.blocking {
        ZIO.attemptBlocking {
          val conn = ds.getConnection()
          try {
            val dsl = DSL.using(conn, dialect)
            val record = actionBuilder(dsl).fetchOne()
            decoder(record, 0)
          } finally conn.close()
        }
      }.refineToOrDie[SQLException]
    }
}
```

### 9.3 Query Builder 配置方式

```scala
package zio.jooq

import org.jooq.SQLDialect

/** 方式 1: 应用级别定义（推荐） */
object db {
  val query = Query.postgres
}
// 使用: import db.query

/** 方式 2: 从配置/环境变量读取 */
object JooqConfig {
  def dialectFromEnv: SQLDialect = sys.env.get("DB_DIALECT") match {
    case Some("postgres") => SQLDialect.POSTGRES
    case Some("mysql")    => SQLDialect.MYSQL
    case Some("h2")       => SQLDialect.H2
    case _                => SQLDialect.DEFAULT
  }

  val query = Query(dialectFromEnv)
}

/** 方式 3: 多数据库支持 */
object databases {
  val pg = Query.postgres
  val mysql = Query.mysql
  val analytics = Query(SQLDialect.CLICKHOUSE)
}
```

### 9.4 使用模式

```scala
import zio.jooq.*
import zio.jooq.dsl.*

// 创建 Query Builder（一次定义）
object db {
  val query = Query.postgres
}
import db.query

// 方式 1: 直接使用
val users = query[User].filter(_.age > 18).execute

// 方式 2: 先获取 SQL 检查
val q = query[User].filter(_.age > 18)
println(q.sql)  // 打印 SQL，无需任何参数
val result = q.execute  // 执行

// 方式 3: 多数据库
val pg = Query.postgres
val mysql = Query.mysql
println(pg[User].filter(_.age > 18).sql)     // PostgreSQL 语法
println(mysql[User].filter(_.age > 18).sql)  // MySQL 语法

// 方式 4: 组合多个查询
val program = for {
  adults <- query[User].filter(_.age >= 18).execute
  orders <- query[Order].filter(o => liftQuery(adults.map(_.id)).contains(o.userId)).execute
} yield (adults, orders)

// 运行 - 只需 provide DataSource
val dsLayer = ZLayer.fromZIO(ZIO.attempt(createDataSource()))
program.provide(dsLayer)
```

---

## 10. Schema 模块（独立）

### 10.1 功能

- 从 case class + 注解生成 CREATE TABLE
- 比较代码 schema 与数据库 schema
- 生成/执行 ALTER TABLE

### 10.2 使用

```scala
val migrator = SchemaMigrator(SQLDialect.POSTGRES)

// 自动迁移
migrator.migrate[User]    // ZIO[DataSource, SQLException, MigrationReport]
migrator.migrate[Order]

// 预览
migrator.preview[User]    // 返回 DDL 语句列表

// 批量迁移
migrator.migrateAll[User, Order, Product]
```

---

## 11. 实现路线图

### Phase 1: 最小可用

1. **Annotation** - `@table`, `@column`
2. **SchemaReader** - 编译期读取注解
3. **Wrapper** - `JooqQuery[T]` 基础结构
4. **Decoder** - 基础类型 + case class 派生
5. **QueryMacro** - `query[T]`, `filter`, `map`

**目标：能执行简单查询**
```scala
query[User].filter(_.age > 18).execute
query[User].filter(_.age > 18).sql  // 打印 SQL
```

### Phase 2: 完整查询

1. `sortBy`, `take`, `drop`
2. `flatMap` (JOIN)
3. `groupBy`, 聚合函数
4. `distinct`, `union`
5. `lift` - 运行时参数绑定

### Phase 3: 动作

1. `insert`, `update`, `delete`
2. `returningGenerated`
3. 批量操作
4. `liftQuery` - 批量参数

### Phase 4: 高级功能

1. 事务支持
2. Schema 迁移模块
3. 流式查询 (ZStream)

---

## 12. 与 Quill 的对比

| 特性 | Quill | zio-jooq |
|------|-------|----------|
| 后端 | 多种 (JDBC, Cassandra...) | 仅 jOOQ |
| SQL 生成 | 自研 Idiom | 委托给 jOOQ |
| 类型系统 | Quat | 直接使用 Scala 类型 |
| AST | 复杂，运行时翻译 | 轻量，编译期翻译 |
| 代码量 | 大 (~50k 行) | 小 (~5k 行目标) |
| 方言支持 | 自己实现 | jOOQ 内置 |

---

## 13. 设计决策记录

### D1: 为什么不继承 Quill 的 Context？

**决策：不继承**

原因：
1. Quill Context 为多后端设计，我们只有 jOOQ
2. Idiom 抽象层对我们无意义
3. 继承会带来不必要的复杂性

### D2: 是否需要 AST？

**决策：可选的轻量 AST**

原因：
1. 直接生成代码性能最优
2. AST 用于 `.sql` 调试功能
3. 未来可支持动态查询组合

### D3: ctx.run(query) vs query.execute

**决策：query.execute（查询即对象）**

原因：
1. 更流畅的 API，无需显式 Context
2. 查询可以独立存在、传递、组合
3. `.sql` 是纯函数，无需任何依赖
4. `.execute` 返回 ZIO，依赖通过 provide 注入
5. 关注点分离：查询定义 vs 查询执行

```scala
// 旧设计
val ctx = ZioJooqContext.postgres
ctx.run(query[User])

// 新设计 - 更简洁
val query = Query.postgres
query[User].execute
query[User].sql  // 纯函数，立即可用
```

### D4: Encoder 策略

**决策：透传给 jOOQ**

原因：
1. jOOQ 自己处理类型转换
2. 我们只需在编译期验证类型兼容性
3. 简化实现

### D5: 注解 vs NamingStrategy

**决策：优先注解，NamingStrategy 作为默认规则**

原因：
1. 注解更明确，便于代码阅读
2. NamingStrategy 可作为批量命名规则
3. 两者可共存：注解覆盖默认策略

### D6: 方言配置方式

**决策：通过 Query Builder 携带方言**

```scala
// 创建携带方言的 Query Builder
val query = Query.postgres

// 使用 - 无需任何额外参数
val q = query[User].filter(_.age > 18)
q.sql      // 方言已在 Wrapper 中
q.execute  // 方言已在 Wrapper 中

// 多数据库支持
val pg = Query.postgres
val mysql = Query.mysql
pg[User].sql     // PostgreSQL 语法
mysql[User].sql  // MySQL 语法
```

原因：
1. 显式配置，代码清晰
2. 方言在编译期注入 Wrapper，无运行时查找开销
3. `.sql` 和 `.execute` 无需任何参数，API 最简洁
4. 支持多数据库场景（不同 builder 对应不同数据库）
5. 与编译期宏行为无冲突（jOOQ DSL 构建与方言无关）

