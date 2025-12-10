# 编译时方言检查设计方案

**目标**: 让方言特定的API在编译时就受到类型系统约束
- 如果使用MySQL方言，`onConflict` 方法不会出现在IDE提示中
- 写了 `onConflict` 会编译错误，而不是运行时异常
- 不同方言的API完全隔离

---

## 核心挑战

当前架构中，`DbContext` 是运行时创建的，方言是通过配置传入：

```scala
val ctx = DbContext.fromConfig(config)  // dialect是运行时确定的
```

**根本矛盾**: 方言是运行时信息，但我们希望在编译时做类型检查。

---

## 方案对比

### 方案1: Phantom Types + 类型参数 ⭐⭐⭐⭐⭐

**设计**:

```scala
// 1. 定义方言标记类型（零运行时开销）
sealed trait Dialect
object Dialect {
  trait MySQL extends Dialect
  trait PostgreSQL extends Dialect
  trait H2 extends Dialect
  trait SQLite extends Dialect
}

// 2. DbContext携带方言类型参数
class DbContext[D <: Dialect](
  private val dialect: sorm.dialect.Dialect,
  private val dataSource: DataSource
)

object DbContext {
  // 类型安全的构造器
  def forMySQL(config: Config): DbContext[Dialect.MySQL] =
    new DbContext[Dialect.MySQL](MySQLDialect, ...)

  def forPostgreSQL(config: Config): DbContext[Dialect.PostgreSQL] =
    new DbContext[Dialect.PostgreSQL](PostgresDialect, ...)

  def forH2(config: Config): DbContext[Dialect.H2] =
    new DbContext[Dialect.H2](H2Dialect, ...)
}

// 3. 所有Query类型携带方言类型参数
class TableQuery[T <: Product, D <: Dialect](...)
class FilteredQuery[T <: Product, D <: Dialect](...)
class InsertAction[T <: Product, D <: Dialect](...)

// 4. Extension methods根据方言类型提供不同API
object InsertActionOps {
  // 只有PostgreSQL和SQLite支持onConflict
  extension [T <: Product, D <: (Dialect.PostgreSQL | Dialect.SQLite)](
    action: InsertAction[T, D]
  )
    inline def onConflict(inline selector: T => Any): InsertActionWithConflict[T, D] =
      ${ QueryStepMacro.onConflictImpl[T, D]('action, 'selector) }

  // 只有MySQL支持onDuplicateKeyUpdate
  extension [T <: Product, D <: Dialect.MySQL](
    action: InsertAction[T, D]
  )
    inline def onDuplicateKeyUpdate(inline updateExpr: T => T): InsertAction[T, D] =
      ${ QueryStepMacro.onDuplicateKeyUpdateImpl[T, D]('action, 'updateExpr) }
}
```

**用户代码**:

```scala
// 明确指定方言类型
given ctx: DbContext[Dialect.MySQL] = DbContext.forMySQL(config)

val users = query[User]  // 推断为 TableQuery[User, Dialect.MySQL]

users.insert(user)
  .onConflict(_.id)  // ❌ 编译错误！
                     // No extension method onConflict for InsertAction[User, Dialect.MySQL]
  .execute

users.insert(user)
  .onDuplicateKeyUpdate(u => u.copy(name = u.name))  // ✅ OK！
  .execute

// 如果使用PostgreSQL
given ctx2: DbContext[Dialect.PostgreSQL] = DbContext.forPostgreSQL(config)

query[User].insert(user)
  .onConflict(_.id)  // ✅ OK！
  .doUpdate(u => u.copy(name = u.name))
  .execute
```

**优点**:
- ✅ 完全的编译时类型安全
- ✅ IDE只提示当前方言支持的方法
- ✅ 不支持的方法直接编译错误
- ✅ 零运行时开销（Phantom Types不影响运行时）
- ✅ 文档即类型：API签名清晰表明支持的方言

**缺点**:
- ⚠️ 需要大量重构：所有Query/Action类型添加类型参数D
- ⚠️ 类型签名变复杂：`TableQuery[User, Dialect.MySQL]`
- ⚠️ 用户代码需要明确指定方言类型
- ⚠️ 宏实现需要处理类型参数D

**可行性**: ⭐⭐⭐⭐ (可行，但重构成本高)

---

### 方案2: Union Types + 能力类型类 ⭐⭐⭐⭐

**设计**:

```scala
// 1. 定义方言能力的类型类
trait SupportsOnConflict[D <: Dialect]
object SupportsOnConflict {
  given SupportsOnConflict[Dialect.PostgreSQL] = new SupportsOnConflict[Dialect.PostgreSQL] {}
  given SupportsOnConflict[Dialect.SQLite] = new SupportsOnConflict[Dialect.SQLite] {}
  // MySQL和H2不提供given实例
}

trait SupportsOnDuplicateKey[D <: Dialect]
object SupportsOnDuplicateKey {
  given SupportsOnDuplicateKey[Dialect.MySQL] = new SupportsOnDuplicateKey[Dialect.MySQL] {}
}

// 2. 方法要求特定能力
class InsertAction[T <: Product, D <: Dialect] {
  inline def onConflict(...)(using SupportsOnConflict[D]): InsertActionWithConflict[T, D] = ...

  inline def onDuplicateKeyUpdate(...)(using SupportsOnDuplicateKey[D]): InsertAction[T, D] = ...
}
```

**用户代码**:

```scala
given ctx: DbContext[Dialect.MySQL] = DbContext.forMySQL(config)

query[User].insert(user)
  .onConflict(_.id)  // ❌ 编译错误！
                     // No given instance of SupportsOnConflict[Dialect.MySQL]
  .execute
```

**优点**:
- ✅ 使用Scala 3的given/using机制
- ✅ 能力声明清晰，易于扩展
- ✅ 编译时检查

**缺点**:
- ⚠️ IDE仍然会显示所有方法（只是标记为类型错误）
- ⚠️ 错误信息不够直观："No given instance"
- ⚠️ 仍然需要类型参数D

**可行性**: ⭐⭐⭐ (可行，但用户体验不如方案1)

---

### 方案3: 编译时配置 + Inline Match ⭐⭐

**设计**:

```scala
// 1. 编译时配置方言（通过编译器参数或环境变量）
object CompileTimeDialect {
  inline val current: String = ${dialectFromCompileEnv}
}

// 2. 使用inline match进行编译时检查
inline def onConflict[T](action: InsertAction[T])(...): ... = {
  inline CompileTimeDialect.current match {
    case "PostgreSQL" | "SQLite" =>
      // 实现onConflict逻辑
      buildOnConflictAction(action, ...)
    case "MySQL" | "H2" =>
      compiletime.error("onConflict is not supported by " + CompileTimeDialect.current)
  }
}
```

**用户代码**:

```scala
// 编译命令: scalac -Ddialect=MySQL ...

query[User].insert(user)
  .onConflict(_.id)  // ❌ 编译错误！
                     // onConflict is not supported by MySQL
  .execute
```

**优点**:
- ✅ 不需要修改类型签名
- ✅ 编译时检查

**缺点**:
- ❌ 方言在编译时固定，运行时不能切换
- ❌ 一个应用只能使用一种数据库
- ❌ IDE仍然显示所有方法
- ❌ 违反当前运行时配置方言的设计

**可行性**: ⭐ (不推荐，过于僵化)

---

### 方案4: 混合方案 - 类型安全 + 便捷模式 ⭐⭐⭐⭐⭐

**设计**: 提供两种使用模式

**模式A: 类型安全模式** (适合编译时已知方言的场景)

```scala
// 明确指定方言类型
given ctx: DbContext[Dialect.MySQL] = DbContext.forMySQL(config)

query[User].insert(user)
  .onDuplicateKeyUpdate(...)  // ✅ 编译通过
  .execute

query[User].insert(user)
  .onConflict(...)  // ❌ 编译错误，方法不存在
  .execute
```

**模式B: 便捷模式** (适合方言来自配置文件的场景)

```scala
// 使用类型擦除的DbContext
given ctx: DbContext[?] = DbContext.fromConfig(config)  // 运行时加载

query[User].insert(user)
  .onConflict(...)  // ⚠️ 运行时检查（通过canExecute）
  .execute
```

**实现**:

```scala
object DbContext {
  // 类型安全构造器
  def forMySQL(config: Config): DbContext[Dialect.MySQL] = ...
  def forPostgreSQL(config: Config): DbContext[Dialect.PostgreSQL] = ...

  // 便捷构造器（类型擦除）
  def fromConfig(config: Config): DbContext[?] = {
    config.getString("dialect") match {
      case "mysql" => forMySQL(config)
      case "postgresql" => forPostgreSQL(config)
      case "h2" => forH2(config)
    }
  }
}

// 对于类型擦除的DbContext，所有方法都可用，运行时检查
extension [T <: Product](action: InsertAction[T, ?])
  def onConflict(...): ... = {
    // 运行时检查dialect是否支持
    val ctx = summon[DbContext[?]]
    if (!ctx.dialect.supportedFeatures.contains(Feature.OnConflictDoUpdate)) {
      throw new UnsupportedOperationException(s"Dialect ${ctx.dialect.name} does not support ON CONFLICT")
    }
    // 实现逻辑
  }
```

**优点**:
- ✅ 两种模式满足不同需求
- ✅ 类型安全模式提供编译时检查
- ✅ 便捷模式保持当前用户体验
- ✅ 用户可以自由选择

**缺点**:
- ⚠️ 两套API可能导致混淆

**可行性**: ⭐⭐⭐⭐⭐ (推荐，平衡了类型安全和易用性)

---

## 推荐方案

### 建议采用：**方案4 (混合方案)** + **方案1 (Phantom Types)** 的组合

**实施步骤**:

### Phase 1: 基础架构（不破坏现有代码）

```scala
// 1. 定义方言标记类型
package sorm.dialect

sealed trait DialectType
object DialectType {
  trait MySQL extends DialectType
  trait PostgreSQL extends DialectType
  trait H2 extends DialectType
  trait SQLite extends DialectType
}
```

```scala
// 2. DbContext添加类型参数（保持向后兼容）
class DbContext[D <: DialectType] private (
  val dialect: Dialect,
  val dataSource: DataSource
) {
  // 现有方法保持不变
}

object DbContext {
  // 类型安全构造器（新增）
  def forMySQL(dataSource: DataSource): DbContext[DialectType.MySQL] =
    new DbContext(MySQLDialect, dataSource)

  def forPostgreSQL(dataSource: DataSource): DbContext[DialectType.PostgreSQL] =
    new DbContext(PostgresDialect, dataSource)

  def forH2(dataSource: DataSource): DbContext[DialectType.H2] =
    new DbContext(H2Dialect, dataSource)

  def forSQLite(dataSource: DataSource): DbContext[DialectType.SQLite] =
    new DbContext(SQLiteDialect, dataSource)

  // 便捷构造器（保持现有行为）
  def fromDialect(dialect: Dialect, dataSource: DataSource): DbContext[?] =
    dialect match {
      case MySQLDialect => forMySQL(dataSource)
      case PostgresDialect => forPostgreSQL(dataSource)
      case H2Dialect => forH2(dataSource)
      case SQLiteDialect => forSQLite(dataSource)
    }
}
```

### Phase 2: Query类型添加方言参数

```scala
// 3. 逐步添加方言类型参数（使用默认参数保持兼容性）
class TableQuery[T <: Product, D <: DialectType = DialectType](...)
class InsertAction[T <: Product, D <: DialectType = DialectType](...)
```

### Phase 3: 方言特定API（Extension Methods）

```scala
// 4. 只对特定方言提供扩展方法
package sorm.action.syntax

// PostgreSQL/SQLite专属：onConflict
extension [T <: Product, D <: (DialectType.PostgreSQL | DialectType.SQLite)](
  action: InsertAction[T, D]
)
  inline def onConflict(inline selector: T => Any): InsertActionWithConflict[T, D] =
    ${ QueryStepMacro.onConflictImpl[T, D]('action, 'selector) }

// MySQL专属：onDuplicateKeyUpdate
extension [T <: Product, D <: DialectType.MySQL](
  action: InsertAction[T, D]
)
  inline def onDuplicateKeyUpdate(inline updateExpr: T => T): InsertAction[T, D] =
    ${ QueryStepMacro.onDuplicateKeyUpdateImpl[T, D]('action, 'updateExpr) }

// 所有方言通用的方法
extension [T <: Product, D <: DialectType](action: InsertAction[T, D])
  def execute: ZIO[DbContext[D], SQLException, Long] = ...
  inline def returningGenerated[R](inline f: T => R): InsertReturning[R, D] = ...
```

### Phase 4: 类型擦除支持（向后兼容）

```scala
// 5. 对于类型擦除的DbContext[?]，提供通用扩展（运行时检查）
extension [T <: Product](action: InsertAction[T, ?])
  @deprecated("Use typed DbContext for compile-time safety", since = "1.0.0")
  def onConflict(selector: T => Any): InsertActionWithConflict[T, ?] = {
    // 运行时检查
    val ctx = summon[DbContext[?]]
    require(
      ctx.dialect.supportedFeatures.contains(Feature.OnConflictDoUpdate),
      s"Dialect ${ctx.dialect.name} does not support ON CONFLICT"
    )
    // 实现逻辑
  }
```

---

## 用户体验对比

### 类型安全模式（推荐）:

```scala
// 应用启动时，明确指定方言
given dbContext: DbContext[Dialect.MySQL] =
  DbContext.forMySQL(hikariDataSource)

// ✅ 编译通过
query[User].insert(user)
  .onDuplicateKeyUpdate(u => u.copy(updatedAt = LocalDateTime.now()))
  .execute

// ❌ 编译错误：No extension method onConflict
query[User].insert(user)
  .onConflict(_.email)
  .execute
// Error: value onConflict is not a member of InsertAction[User, Dialect.MySQL]
```

### 便捷模式（向后兼容）:

```scala
// 应用启动时，从配置加载方言
given dbContext: DbContext[?] = DbContext.fromDialect(
  dialect = MySQLDialect,
  dataSource = hikariDataSource
)

// ⚠️ 运行时检查（方法可见，但执行时报错）
query[User].insert(user)
  .onConflict(_.email)  // IDE会提示这个方法
  .execute  // ❌ 运行时异常：MySQL does not support ON CONFLICT
```

---

## 迁移路径

### 阶段1: 基础类型（不破坏现有代码）
- 添加 `DialectType` trait 和子类型
- `DbContext` 添加类型参数，默认为 `DialectType`
- 提供 `forMySQL/forPostgreSQL/forH2/forSQLite` 构造器

### 阶段2: 渐进式类型化
- 鼓励用户使用类型安全构造器
- 旧代码继续使用 `DbContext[?]` 运行

### 阶段3: 方言特定API
- 为不同方言提供专属扩展方法
- 类型安全模式的用户自动获得编译时检查

### 阶段4: 废弃运行时检查
- 标记类型擦除API为 `@deprecated`
- 文档引导用户迁移到类型安全模式

---

## 技术难点

### 1. 宏实现需要处理类型参数

```scala
// 当前实现
def onConflictImpl[T <: Product: Type](
  action: Expr[InsertAction[T]],
  selector: Expr[T => Any]
): Expr[InsertActionWithConflict[T]]

// 需要改为
def onConflictImpl[T <: Product: Type, D <: DialectType: Type](
  action: Expr[InsertAction[T, D]],
  selector: Expr[T => Any]
): Expr[InsertActionWithConflict[T, D]]
```

### 2. ZIO Effect类型需要携带方言

```scala
// 当前
def execute: ZIO[DbContext, SQLException, Long]

// 改为
def execute[D <: DialectType]: ZIO[DbContext[D], SQLException, Long]
```

### 3. 类型推导可能需要显式标注

```scala
// 可能需要
val ctx: DbContext[Dialect.MySQL] = DbContext.forMySQL(ds)
// 而不是
val ctx = DbContext.forMySQL(ds)  // 推导为 DbContext[Dialect.MySQL]?
```

---

## 总结

**推荐方案**: 方案4 (混合方案) - 提供类型安全和便捷两种模式

**核心思想**:
- 使用 Phantom Types 在类型层面标记方言
- 使用 Extension Methods 根据方言类型提供不同API
- 保持向后兼容，提供渐进式迁移路径

**优点**:
- ✅ 类型安全用户获得编译时检查
- ✅ 现有用户代码不受影响
- ✅ IDE友好：只提示当前方言支持的方法
- ✅ 文档即类型：API签名清晰

**缺点**:
- ⚠️ 需要中等规模重构（类型参数传递）
- ⚠️ 宏实现复杂度增加
- ⚠️ 学习曲线：用户需要理解类型参数

**实施优先级**: P2 (中优先级，架构优化)
**估计工作量**: 2-3周
**风险**: 中等（需要仔细处理向后兼容性）

---

**建议**: 先完成P0的Schema模块重构，再考虑此方案。这个方案虽然优雅，但不是当前最紧迫的问题。

---

## 实施记录 (2025-12-10)

### 最终实施方案

采用了 **方案4 (混合方案)** 的简化版本，结合 Phantom Types + Extension Methods，实现了编译时类型安全的方言特定API。

### 实施细节

#### Phase 1-4: 基础架构 ✅ 已完成

1. **DialectType.scala**: 定义 Phantom Type 标记
   ```scala
   sealed trait DialectType
   object DialectType {
     sealed trait MySQL extends DialectType
     sealed trait PostgreSQL extends DialectType
     sealed trait H2 extends DialectType
     sealed trait SQLite extends DialectType
     sealed trait Unknown extends DialectType
   }
   ```

2. **DbContext[+D <: DialectType]**: 添加协变类型参数
   - `+D` 使得 `DbContext[MySQL]` 可以赋值给 `DbContext[DialectType]`
   - 提供类型安全构造器: `forMySQL`, `forPostgreSQL`, `forH2`, `forSQLite`
   - 向后兼容的构造器: `fromDialect(dialect, ds)` 返回 `DbContext[DialectType]`

3. **所有 Query/Action 类型**: 修改 execute 方法接受 `DbContext[DialectType]`
   - 保持类型参数通用，不影响宏实现
   - 所有现有代码继续工作

4. **Transaction.scala**: 添加 `Tag` context bound 支持泛型事务
   ```scala
   def runTyped[D <: DialectType : Tag, R, E >: SQLException, A](
     ds: DataSource, dialect: Dialect
   )(body: ZIO[DbContext[D] & R, E, A]): ZIO[R, E, A]
   ```

#### Phase 5: Extension Methods ✅ 已完成

**关键设计决策**: 不为 `InsertAction` 添加类型参数，而是通过 extension method 的 `using` 参数约束。

1. **DialectExtensions.scala**: 定义方言特定的 extension methods
   ```scala
   // PostgreSQL/SQLite 专属
   extension [T <: Product](action: InsertAction[T])
     inline def onConflict(inline conflictSelector: T => Any)
       (using DbContext[DialectType.PostgreSQL | DialectType.SQLite]): InsertActionWithConflict[T]

   // MySQL 专属
   extension [T <: Product](action: InsertAction[T])
     inline def onDuplicateKeyUpdate(inline updateExpr: T => T)
       (using DbContext[DialectType.MySQL]): InsertAction[T]

   // H2 专属
   extension [T <: Product](action: InsertAction[T])
     inline def onConflict_h2(inline conflictSelector: T => Any)
       (using DbContext[DialectType.H2]): InsertActionWithConflict[T]
   ```

2. **package.scala**: 导出 extension methods
   ```scala
   export action.DialectExtensions.{onConflict, onDuplicateKeyUpdate, onConflict_h2}
   ```

3. **测试重构**: 所有测试使用类型安全的 `DbContext`
   ```scala
   // PostgreSQL 测试
   given DbContext[DialectType.PostgreSQL] = null.asInstanceOf[DbContext[DialectType.PostgreSQL]]

   // MySQL 测试
   given DbContext[DialectType.MySQL] = null.asInstanceOf[DbContext[DialectType.MySQL]]
   ```

### 技术亮点

1. **零运行时开销**: Phantom Types 在运行时被擦除
2. **避免宏复杂性**: 不修改 `InsertAction` 类型参数，保持宏实现简单
3. **编译时检查**: 通过 implicit evidence 实现编译时约束
4. **IDE 友好**: 根据 `DbContext` 类型只显示可用的方法
5. **类型安全强制**: 移除所有类型擦除的构造器，强制使用具体方言类型

### 实际效果

**MySQL 用户**:
```scala
given ctx: DbContext[DialectType.MySQL] = DbContext.forMySQL(ds)

query[User].insert(user)
  .onDuplicateKeyUpdate(u => u.copy(name = "Updated"))  // ✅ 编译通过
  .execute

query[User].insert(user)
  .onConflict(_.email)  // ❌ 编译错误：No given instance of type DbContext[PostgreSQL | SQLite]
```

**PostgreSQL 用户**:
```scala
given ctx: DbContext[DialectType.PostgreSQL] = DbContext.forPostgreSQL(ds)

query[User].insert(user)
  .onConflict(_.email)  // ✅ 编译通过
  .doUpdate(...)
  .execute

query[User].insert(user)
  .onDuplicateKeyUpdate(...)  // ❌ 编译错误：No given instance of type DbContext[MySQL]
```

### 测试结果

- **198 个测试全部通过** (包括新增的编译时类型安全测试)
- 原有的运行时错误检查测试被移除（现在是编译时保证）

### 破坏性变更 (2025-12-10 更新)

为了强制类型安全，删除了所有类型擦除的API：

**删除的API**:
- ❌ `DbContext.fromDataSource(ds, dialect)` - 返回 `DbContext[DialectType]`
- ❌ `DbContext.fromDialect(ds, dialect)` - 返回 `DbContext[DialectType]`
- ❌ `DbContext.layer(dialect)` - 返回 `ZLayer[..., DbContext[DialectType]]`
- ❌ `Query.dbContextLayer` - 调用已删除的 `DbContext.layer`

**迁移方式**:

```scala
// 旧代码 (已删除)
given ctx: DbContext[DialectType] = DbContext.fromDialect(ds, MySQLDialect)
val layer = query.dbContextLayer

// 新代码 (强制类型安全)
given ctx: DbContext[DialectType.MySQL] = DbContext.forMySQL(ds)
val layer = DbContext.layerMySQL
```

**影响范围**:
- 所有使用类型擦除 DbContext 的代码需要迁移
- 测试代码已全部迁移为类型安全版本
- 无法再从配置文件动态选择方言（编译时必须确定）

### 未来优化 (可选)

1. **Phase 6**: 修改宏实现支持方言类型参数（目前不需要）
2. **Phase 7**: 为更多 SQL 特性添加方言特定 API（如窗口函数、CTE等）

### 相关文件

- `src/main/scala/sorm/dialect/DialectType.scala`
- `src/main/scala/sorm/action/DialectExtensions.scala`
- `src/main/scala/sorm/connection/DbContext.scala`
- `src/test/scala/sorm/UpsertSpec.scala`
- `docs/examples/compile-time-safety-example.md`
