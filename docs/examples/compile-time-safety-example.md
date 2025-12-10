# 编译时类型安全示例

SORM 通过 Phantom Types 和 Extension Methods 实现了方言特定的编译时类型安全。

## 基本用法

### PostgreSQL: 使用 onConflict

```scala
import sorm.*
import sorm.dialect.{DialectType, PostgresDialect}
import sorm.connection.DbContext
import javax.sql.DataSource

// 定义实体
case class User(id: Long, name: String, email: String) derives Decoder

// 创建类型安全的 DbContext
given dbContext: DbContext[DialectType.PostgreSQL] =
  DbContext.forPostgreSQL(dataSource)

val query = Query(PostgresDialect)

// ✅ 编译通过 - PostgreSQL 支持 ON CONFLICT
val upsertAction = query[User]
  .insert(User(1, "Alice", "alice@example.com"))
  .onConflict(_.email)
  .doUpdate(u => u.copy(name = "Alice Updated"))
  .execute

// ❌ 编译错误 - PostgreSQL 不支持 onDuplicateKeyUpdate
val wrongAction = query[User]
  .insert(User(1, "Alice", "alice@example.com"))
  .onDuplicateKeyUpdate(u => u.copy(name = "Alice Updated"))
  // Error: No given instance of type DbContext[DialectType.MySQL] was found
```

### MySQL: 使用 onDuplicateKeyUpdate

```scala
import sorm.*
import sorm.dialect.{DialectType, MySQLDialect}
import sorm.connection.DbContext

case class User(id: Long, name: String, email: String) derives Decoder

// 创建类型安全的 DbContext
given dbContext: DbContext[DialectType.MySQL] =
  DbContext.forMySQL(dataSource)

val query = Query(MySQLDialect)

// ✅ 编译通过 - MySQL 支持 ON DUPLICATE KEY UPDATE
val upsertAction = query[User]
  .insert(User(1, "Alice", "alice@example.com"))
  .onDuplicateKeyUpdate(u => u.copy(name = "Alice Updated"))
  .execute

// ❌ 编译错误 - MySQL 不支持 onConflict
val wrongAction = query[User]
  .insert(User(1, "Alice", "alice@example.com"))
  .onConflict(_.email)
  // Error: No given instance of type DbContext[DialectType.PostgreSQL | DialectType.SQLite] was found
```

### SQLite: 使用 onConflict

```scala
import sorm.*
import sorm.dialect.{DialectType, SQLiteDialect}
import sorm.connection.DbContext

case class User(id: Long, name: String, email: String) derives Decoder

// 创建类型安全的 DbContext
given dbContext: DbContext[DialectType.SQLite] =
  DbContext.forSQLite(dataSource)

val query = Query(SQLiteDialect)

// ✅ 编译通过 - SQLite 支持 ON CONFLICT
val upsertAction = query[User]
  .insert(User(1, "Alice", "alice@example.com"))
  .onConflict(_.email)
  .doUpdate(u => u.copy(name = "Alice Updated"))
  .execute
```

### H2: 使用 onConflict_h2

```scala
import sorm.*
import sorm.dialect.{DialectType, H2Dialect}
import sorm.connection.DbContext

case class User(id: Long, name: String, email: String) derives Decoder

// 创建类型安全的 DbContext
given dbContext: DbContext[DialectType.H2] =
  DbContext.forH2(dataSource)

val query = Query(H2Dialect)

// ✅ 编译通过 - H2 支持 ON CONFLICT (使用 onConflict_h2)
val upsertAction = query[User]
  .insert(User(1, "Alice", "alice@example.com"))
  .onConflict_h2(_.email)
  .doUpdate(u => u.copy(name = "Alice Updated"))
  .execute
```

## IDE 支持

### PostgreSQL 环境

当你在使用 `DbContext[DialectType.PostgreSQL]` 时，IDE 会：

- ✅ 自动补全建议 `.onConflict()`
- ❌ 不显示 `.onDuplicateKeyUpdate()`

### MySQL 环境

当你在使用 `DbContext[DialectType.MySQL]` 时，IDE 会：

- ✅ 自动补全建议 `.onDuplicateKeyUpdate()`
- ❌ 不显示 `.onConflict()`

## 迁移指南

### 从类型擦除的 DbContext 迁移

**之前的代码** (运行时检查):

```scala
// 类型擦除，运行时检查
given dbContext: DbContext[DialectType] =
  DbContext.fromDialect(MySQLDialect, dataSource)

val action = query[User]
  .insert(user)
  .onConflict(_.email)  // ⚠️ 运行时可能抛出 UnsupportedOperationException
  .execute
```

**迁移后的代码** (编译时检查):

```scala
// 类型安全，编译时检查
given dbContext: DbContext[DialectType.MySQL] =
  DbContext.forMySQL(dataSource)

val action = query[User]
  .insert(user)
  .onDuplicateKeyUpdate(u => u.copy(name = "Updated"))  // ✅ 编译时保证正确
  .execute
```

## 多方言支持

如果你的应用需要同时支持多个数据库，可以使用抽象层：

```scala
trait DatabaseOperations[D <: DialectType] {
  given dbContext: DbContext[D]

  def upsertUser(user: User): ZIO[Any, Throwable, Long]
}

class PostgreSQLOps(using val dbContext: DbContext[DialectType.PostgreSQL])
  extends DatabaseOperations[DialectType.PostgreSQL] {

  override def upsertUser(user: User) =
    query[User]
      .insert(user)
      .onConflict(_.email)
      .doUpdate(_ => user)
      .execute
}

class MySQLOps(using val dbContext: DbContext[DialectType.MySQL])
  extends DatabaseOperations[DialectType.MySQL] {

  override def upsertUser(user: User) =
    query[User]
      .insert(user)
      .onDuplicateKeyUpdate(_ => user)
      .execute
}
```

## 技术原理

### Phantom Types

```scala
sealed trait DialectType

object DialectType {
  sealed trait MySQL extends DialectType
  sealed trait PostgreSQL extends DialectType
  sealed trait SQLite extends DialectType
  sealed trait H2 extends DialectType
}

trait DbContext[+D <: DialectType] {
  def dialect: Dialect
  // ...
}
```

类型参数 `D` 在运行时会被擦除，**零运行时开销**。

### Extension Methods

```scala
// PostgreSQL/SQLite 专属
extension [T <: Product](action: InsertAction[T])
  inline def onConflict(inline selector: T => Any)
    (using DbContext[DialectType.PostgreSQL | DialectType.SQLite]): InsertActionWithConflict[T] =
      ???

// MySQL 专属
extension [T <: Product](action: InsertAction[T])
  inline def onDuplicateKeyUpdate(inline updateExpr: T => T)
    (using DbContext[DialectType.MySQL]): InsertAction[T] =
      ???
```

通过 `using` 参数约束，编译器只在作用域内存在对应类型的 `DbContext` 时才允许调用该方法。

## 优势

1. **编译时错误检查**: 错误在编译时被捕获，而不是运行时
2. **IDE 智能提示**: IDE 只显示当前方言支持的方法
3. **类型安全**: 无法误用不支持的 SQL 语法
4. **零运行时开销**: Phantom Types 在运行时被擦除
5. **可扩展**: 易于为新方言添加特定方法
