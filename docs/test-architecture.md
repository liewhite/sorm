# SORM 正交测试架构设计

## 当前覆盖率分析

| 模块 | 覆盖率 | 问题 |
|------|--------|------|
| sorm.dsl | 100% | - |
| sorm.dialect | 77.52% | 边界条件未覆盖 |
| sorm.query | 72.69% | 链式组合测试冗余 |
| sorm.ast | 55.19% | 部分表达式类型未测试 |
| sorm.action | 52.86% | Upsert 执行未测试 |
| sorm.schema | 33.98% | Migrator/SchemaOps 未覆盖 |
| sorm.macro | 33.62% | 默认值解析等未覆盖 |
| sorm.codec | 31.68% | 大部分类型编解码未测试 |
| sorm.connection | 28.99% | 连接池配置未测试 |

**总体覆盖率: 52.32%**

## 正交测试设计原则

### 核心思想：维度分离

```
当前问题:
  方言(4) × 操作(8) × 数据类型(10) = 320 组合测试

正交设计:
  方言测试(4) + 操作测试(8) + 类型测试(10) = 22 独立测试
  + 少量组合验证 = ~50 测试
```

### 五大独立测试维度

```
┌─────────────────────────────────────────────────────────────┐
│                     测试架构分层                              │
├─────────────────────────────────────────────────────────────┤
│  Layer 4: 端到端测试 (少量)                                   │
│    └── 代表性场景的完整流程验证                                │
├─────────────────────────────────────────────────────────────┤
│  Layer 3: 集成测试 (H2执行)                                   │
│    └── 验证 SQL 能正确执行，只在 H2 上测试                     │
├─────────────────────────────────────────────────────────────┤
│  Layer 2: 组件测试 (SQL渲染)                                  │
│    └── 验证 AST → SQL 字符串，所有方言                        │
├─────────────────────────────────────────────────────────────┤
│  Layer 1: 单元测试 (纯函数)                                   │
│    ├── Query操作 → AST 变换                                  │
│    ├── Codec: 类型编解码                                     │
│    ├── SchemaDiff: 变更检测                                  │
│    └── Connection: 配置生成                                  │
└─────────────────────────────────────────────────────────────┘
```

## 维度 1: Query 操作测试 (AST 生成)

**目标**: 验证每个 Query 操作生成正确的 AST，不涉及 SQL 渲染或执行

**测试文件**: `unit/QueryAstSpec.scala`

```scala
// 每个操作独立测试
suite("Query AST Generation")(
  suite("TableQuery")(
    test("generates SelectStmt with all columns"),
    test("generates correct table reference")
  ),
  suite("FilteredQuery")(
    test("generates WHERE clause in AST"),
    test("preserves previous AST state")
  ),
  suite("MappedQuery")(
    test("generates column projection"),
    test("handles single field projection"),
    test("handles tuple projection")
  ),
  suite("SortedQuery")(
    test("generates ORDER BY clause"),
    test("handles multiple sort columns"),
    test("handles NULLS FIRST/LAST")
  ),
  suite("LimitedQuery")(
    test("generates LIMIT clause"),
    test("generates OFFSET clause")
  ),
  suite("DistinctQuery")(
    test("sets distinct flag in AST")
  ),
  suite("GroupedQuery")(
    test("generates GROUP BY clause"),
    test("generates HAVING clause")
  ),
  suite("JoinedQuery")(
    test("generates JOIN clause"),
    test("handles different join types")
  )
)
```

**不需要测试**:
- filter → sortBy → take 等链式组合（各操作独立正确即组合正确）

## 维度 2: 方言测试 (SQL 渲染)

**目标**: 验证每种方言正确渲染 SQL

**测试文件**: `dialect/DialectRenderSpec.scala`

**现有 `DialectComprehensiveSpec` 已经做得很好**，保持正交结构:

```scala
// 方言 × SQL语句类型 矩阵
val allDialects = List(H2, PostgreSQL, MySQL, SQLite)
val allStatements = List(SELECT, INSERT, UPDATE, DELETE, DDL)

// 正交测试：每个方言测试所有语句类型
allDialects.foreach { dialect =>
  allStatements.foreach { stmtType =>
    test(s"$dialect renders $stmtType correctly")
  }
}

// 方言特性测试
test("H2/PostgreSQL support ILIKE, MySQL/SQLite don't")
test("PostgreSQL/SQLite support RETURNING, MySQL doesn't")
test("MySQL uses ON DUPLICATE KEY, others use ON CONFLICT")
```

## 维度 3: 执行测试 (QueryExecutor)

**目标**: 验证 SQL 能正确执行，只在 H2 上测试

**测试文件**: `integration/QueryExecutionSpec.scala`

```scala
// 只在 H2 上测试执行
suite("Query Execution (H2)")(
  // 每种操作类型各一个执行测试
  test("SELECT execution returns correct results"),
  test("INSERT execution inserts rows"),
  test("UPDATE execution modifies rows"),
  test("DELETE execution removes rows"),

  // 边界条件
  test("empty result returns empty list"),
  test("single result with executeSingle"),
  test("optional result with executeOption"),

  // 事务
  test("transaction commits on success"),
  test("transaction rollbacks on failure"),
  test("savepoint allows partial rollback")
)
```

**不需要在其他方言重复执行测试** - SQL 渲染正确性已在维度2验证

## 维度 4: Codec 测试

**目标**: 验证每种数据类型的编解码

**测试文件**: `unit/CodecSpec.scala`

```scala
// 每种类型独立测试
suite("Decoder")(
  // 基础类型
  test("decode Int"),
  test("decode Long"),
  test("decode Short"),
  test("decode Byte"),
  test("decode Float"),
  test("decode Double"),
  test("decode BigDecimal"),
  test("decode Boolean"),
  test("decode String"),

  // 时间类型
  test("decode Instant"),
  test("decode OffsetDateTime"),
  test("decode ZonedDateTime"),

  // 特殊类型
  test("decode UUID"),
  test("decode Array[Byte]"),
  test("decode Option[T] with value"),
  test("decode Option[T] with null"),

  // 组合类型
  test("decode Tuple2"),
  test("decode Tuple3"),
  test("decode case class"),
  test("decoder arity calculation")
)

suite("Encoder")(
  // 对应的编码测试
  test("encode Int"),
  test("encode Option None as null"),
  ...
)

suite("FieldEncoder")(
  test("extract fields from case class"),
  test("handle Option fields"),
  test("handle nested types")
)
```

## 维度 5: Schema 测试

**目标**: 验证 Schema 变更检测和 DDL 生成

**测试文件**: `unit/SchemaDiffSpec.scala`

```scala
suite("SchemaDiff")(
  // 每种变更类型独立测试
  test("detect missing table → CreateTable"),
  test("detect new column → AddColumn"),
  test("detect removed column → DropColumn"),
  test("detect type change → AlterColumn"),
  test("detect nullability change → AlterColumn"),
  test("detect autoIncrement change → AlterColumn"),
  test("detect new index → AddIndex"),
  test("detect removed index → DropIndex"),
  test("detect PK addition → AddPrimaryKey"),
  test("detect PK removal → DropPrimaryKey"),

  // 边界条件
  test("empty diff when no changes"),
  test("case-insensitive column comparison"),
  test("case-insensitive index comparison")
)

suite("SchemaDiff.toSql")(
  // 每种方言生成正确的 DDL
  allDialects.foreach { dialect =>
    test(s"$dialect generates correct ALTER TABLE ADD COLUMN"),
    test(s"$dialect generates correct ALTER TABLE DROP COLUMN"),
    test(s"$dialect generates correct CREATE INDEX"),
    ...
  }
)
```

## 维度 6: Connection 测试

**目标**: 验证连接池配置和事务管理

**测试文件**: `unit/ConnectionSpec.scala`

```scala
suite("PoolConfig")(
  test("simple config with URL only"),
  test("h2InMemory generates correct URL"),
  test("postgres generates correct URL"),
  test("mysql generates correct URL"),
  test("custom pool settings applied")
)

suite("ConnectionPool")(
  test("creates HikariDataSource"),
  test("closes DataSource on release"),
  test("layer provides DataSource")
)

suite("DbContext")(
  test("standard context uses DataSource"),
  test("transactional context uses Connection")
)
```

## 测试文件结构重组

```
src/test/scala/sorm/
├── unit/                           # 单元测试 (无数据库)
│   ├── QueryAstSpec.scala          # Query → AST
│   ├── CodecSpec.scala             # 编解码器
│   ├── SchemaDiffSpec.scala        # Schema 变更检测
│   └── ConnectionConfigSpec.scala  # 连接配置
│
├── dialect/                        # 方言测试 (SQL渲染)
│   └── DialectRenderSpec.scala     # AST → SQL (所有方言)
│
├── integration/                    # 集成测试 (H2执行)
│   ├── QueryExecutionSpec.scala    # 查询执行
│   ├── CrudExecutionSpec.scala     # CRUD执行
│   ├── TransactionSpec.scala       # 事务测试
│   └── MigrationExecutionSpec.scala# 迁移执行
│
└── e2e/                           # 端到端测试 (可选)
    └── FullWorkflowSpec.scala     # 完整工作流
```

## 测试数量对比

| 类别 | 重构前 | 重构后 | 说明 |
|------|--------|--------|------|
| Query操作组合 | ~100 | ~20 | 去除冗余组合 |
| 方言测试 | ~200 | ~150 | 保持正交结构 |
| Codec测试 | ~20 | ~40 | 增加类型覆盖 |
| Schema测试 | ~50 | ~60 | 增加边界条件 |
| Connection测试 | ~5 | ~15 | 增加配置测试 |
| 执行测试 | ~100 | ~30 | 只在H2执行 |
| **总计** | **~475** | **~315** | **-34%** |

## 预期覆盖率提升

| 模块 | 当前 | 目标 | 方法 |
|------|------|------|------|
| sorm.codec | 31.68% | 80%+ | 增加类型测试 |
| sorm.connection | 28.99% | 70%+ | 增加配置测试 |
| sorm.schema | 33.98% | 75%+ | 增加 SchemaOps 测试 |
| sorm.macro | 33.62% | 60%+ | 测试默认值解析 |
| **总体** | **52.32%** | **75%+** | - |

## 实施计划

1. **Phase 1**: 重组测试目录结构
2. **Phase 2**: 实现 unit/ 下的单元测试
3. **Phase 3**: 重构 integration/ 执行测试
4. **Phase 4**: 清理冗余测试
5. **Phase 5**: 验证覆盖率达标
