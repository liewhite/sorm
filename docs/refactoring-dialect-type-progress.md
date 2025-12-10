# 方言类型重构进度

**时间**: 2025-12-10
**目标**: 添加编译时方言检查，实现Phantom Types + Extension Methods方案

---

## ✅ 已完成

### Phase 1: 基础类型定义
- ✅ 创建 `DialectType` trait 和子类型 (MySQL, PostgreSQL, H2, SQLite, Unknown)
- ✅ 文件: `src/main/scala/sorm/dialect/DialectType.scala`

### Phase 2: DbContext重构
- ✅ `DbContext` 添加协变类型参数 `+D <: DialectType`
- ✅ 添加类型安全构造器: `forMySQL`, `forPostgreSQL`, `forH2`, `forSQLite`
- ✅ 保留向后兼容的便捷构造器: `fromDataSource`, `fromDialect`
- ✅ 添加类型安全的ZLayer构造器
- ✅ `Transaction` 添加类型安全的 `runTyped` 和 `withSavepoint`
- ✅ 文件:
  - `src/main/scala/sorm/connection/DbContext.scala`
  - `src/main/scala/sorm/connection/Transaction.scala`

### Phase 3: 修复Executable trait
- ✅ 所有execute方法改为 `ZIO[DbContext[DialectType], ...]`
- ✅ 文件: `src/main/scala/sorm/query/Executable.scala`

---

## 🚧 进行中

### Phase 4: 批量修复编译错误

当前需要修复约50+个文件中的`DbContext`类型引用，从：
```scala
ZIO[DbContext, SQLException, A]
```
改为：
```scala
ZIO[DbContext[DialectType], SQLException, A]
```

**影响的文件分类**:

#### 1. Query模块 (需要全部修复)
- `QueryExecutor.scala` - 核心执行器，所有方法签名
- `AggregateQuery.scala`
- `GroupedAggregateQuery.scala`
- `RawQuery.scala`

#### 2. Action模块 (需要全部修复)
- `InsertAction.scala`
- `InsertReturning.scala`
- `UpdateAction.scala`
- `DeleteAction.scala`

#### 3. DSL模块
- `Query.scala` - transaction/withSavepoint/dbContextLayer

#### 4. Schema模块 (暂不修改)
- Schema模块将在另一个重构中处理

---

## 📋 修复策略

### 选项A: 手动逐个修改 (稳健但慢)
- 逐个文件修改并测试
- 优点: 可控，每步都能验证
- 缺点: 耗时长

### 选项B: 批量查找替换 (快速但需验证)
- 使用sed/awk批量替换 `ZIO[DbContext,` → `ZIO[DbContext[DialectType],`
- 优点: 快速
- 缺点: 可能有漏网之鱼，需要编译验证

### 选项C: 分模块修复 (推荐)
1. 先修复QueryExecutor (核心)
2. 再修复Action模块
3. 再修复DSL模块
4. 最后运行测试验证

---

## 🎯 下一步行动

### 建议: 采用选项C - 分模块修复

**Step 1: 修复QueryExecutor** (最优先)
```bash
# 文件: src/main/scala/sorm/query/QueryExecutor.scala
# 需要修改所有返回类型中的DbContext
```

**Step 2: 修复Action模块**
```bash
# 文件: src/main/scala/sorm/action/*.scala
# 修改所有execute方法的返回类型
```

**Step 3: 修复DSL模块**
```bash
# 文件: src/main/scala/sorm/dsl/Query.scala
# 修改transaction, withSavepoint, dbContextLayer
```

**Step 4: 编译验证**
```bash
sbt compile
```

**Step 5: 运行测试**
```bash
sbt test
```

---

## ⚠️ 注意事项

1. **保持向后兼容**: 所有使用`DbContext[DialectType]`的地方都是类型擦除的，保持现有行为
2. **不破坏API**: 用户代码不需要修改，可以继续使用
3. **渐进式类型化**: 后续可以逐步为特定API添加更精确的类型
4. **测试覆盖**: 确保所有现有测试通过

---

## 💡 后续优化方向

### Phase 5: Extension Methods (下一步)
创建方言特定的Extension Methods：
- `InsertAction.onConflict` - 只对PostgreSQL/SQLite可用
- `InsertAction.onDuplicateKeyUpdate` - 只对MySQL可用

### Phase 6: 宏支持 (可选)
修改宏以传递方言类型参数，实现完全的类型安全。

### Phase 7: 文档更新
- 更新README，展示类型安全的用法
- 添加迁移指南

---

## 🔧 临时绕过方案

如果希望先让代码编译通过，可以：

1. 添加类型别名 (临时方案):
```scala
// 在package.scala中
package object sorm {
  type UntypedDbContext = DbContext[DialectType]
}
```

2. 使用类型别名替换所有 `DbContext`:
```bash
find src -name "*.scala" -exec sed -i '' 's/ZIO\[DbContext,/ZIO[UntypedDbContext,/g' {} \;
```

3. 编译验证后，逐步替换回去

---

**建议**: 继续采用分模块修复策略，不使用临时绕过方案。保持代码清晰。
