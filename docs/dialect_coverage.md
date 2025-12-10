# 方言覆盖分析

## DSL 支持的 SQL 特性

### 1. SELECT 语句
- ✓ SELECT columns (*, 指定列, 表达式, 别名)
- ✓ DISTINCT
- ✓ FROM (表引用, 表别名, JOIN, 子查询)
- ✓ WHERE 条件
- ✓ GROUP BY
- ✓ HAVING
- ✓ ORDER BY (ASC/DESC, NULLS FIRST/LAST)
- ✓ LIMIT / OFFSET

### 2. INSERT 语句
- ✓ 基本 INSERT
- ✓ 批量 INSERT (多行)
- ✓ RETURNING 子句 (PostgreSQL/SQLite/H2*)
- ✓ UPSERT:
  - ON CONFLICT ... DO UPDATE (PostgreSQL/SQLite)
  - ON CONFLICT ... DO NOTHING (PostgreSQL/SQLite)
  - ON DUPLICATE KEY UPDATE (MySQL)

### 3. UPDATE 语句
- ✓ SET assignments (单列/多列)
- ✓ WHERE 条件
- ✓ RETURNING 子句 (PostgreSQL/SQLite)

### 4. DELETE 语句
- ✓ WHERE 条件
- ✓ RETURNING 子句 (PostgreSQL/SQLite)

### 5. CREATE TABLE 语句
- ✓ IF NOT EXISTS
- ✓ 列定义 (名称, 类型, nullable, autoIncrement, default)
- ✓ PRIMARY KEY
- ✓ 19种数据类型支持

### 6. ValueExpr 表达式
- ✓ ColumnRef (列引用, 带表名限定)
- ✓ Literal (字面量)
- ✓ BinaryOp (13种运算符):
  - 比较: =, <>, <, <=, >, >=
  - 逻辑: AND, OR
  - 算术: +, -, *, /, %
  - 字符串: LIKE, ILIKE, ||
- ✓ UnaryOp (4种运算符):
  - NOT, IS NULL, IS NOT NULL, Negative (-)
- ✓ 聚合函数:
  - COUNT(*), COUNT(expr), COUNT(DISTINCT expr)
  - SUM, AVG, MIN, MAX
- ✓ FunctionCall (通用函数调用)
- ✓ InExpr (IN 表达式)
- ✓ BetweenExpr (BETWEEN 表达式)
- ✓ CaseExpr (CASE WHEN 表达式)
- ✓ SubqueryExpr (子查询)

### 7. FROM 子句
- ✓ TableRef (表引用, 表别名)
- ✓ JoinClause (INNER/LEFT/RIGHT/FULL/CROSS JOIN)
- ✓ SubqueryFrom (子查询作为FROM)

## 方言特性支持矩阵

| 特性 | H2 | PostgreSQL | MySQL | SQLite |
|-----|-----|-----------|--------|---------|
| **标识符引用** | `"name"` | `"name"` | `` `name` `` | `"name"` |
| **RETURNING** | ✓* | ✓ | ✗ | ✓ |
| **NULLS FIRST/LAST** | ✓ | ✓ | ✓ | ✗ |
| **LIMIT/OFFSET** | ✓ | ✓ | ✓ | ✓ |
| **AUTO_INCREMENT** | ✓ | SERIAL | ✓ | ✓ |
| **ON CONFLICT DO UPDATE** | ✗ | ✓ | ✗ | ✓ |
| **ON CONFLICT DO NOTHING** | ✗ | ✓ | ✗ | ✓ |
| **ON DUPLICATE KEY UPDATE** | ✗ | ✗ | ✓ | ✗ |
| **ILIKE** | ✓ | ✓ | ✗ | ✗ |

*注：H2的RETURNING通过RETURN_GENERATED_KEYS实现

## 数据类型映射

| AST DataType | H2 | PostgreSQL | MySQL | SQLite |
|-------------|-----|-----------|--------|---------|
| Integer | INTEGER | INTEGER | INT | INTEGER |
| BigInt | BIGINT | BIGINT | BIGINT | INTEGER |
| SmallInt | SMALLINT | SMALLINT | SMALLINT | INTEGER |
| Decimal(p,s) | DECIMAL(p,s) | DECIMAL(p,s) | DECIMAL(p,s) | REAL |
| Real | REAL | REAL | FLOAT | REAL |
| DoublePrecision | DOUBLE PRECISION | DOUBLE PRECISION | DOUBLE | REAL |
| Boolean | BOOLEAN | BOOLEAN | BOOLEAN | INTEGER |
| Varchar(n) | VARCHAR(n) | VARCHAR(n) | VARCHAR(n) | TEXT |
| Text | CLOB | TEXT | TEXT | TEXT |
| Date | DATE | DATE | DATE | TEXT |
| Time | TIME | TIME | TIME | TEXT |
| Timestamp | TIMESTAMP | TIMESTAMP | TIMESTAMP | TEXT |
| TimestampWithTimezone | TIMESTAMP WITH TIME ZONE | TIMESTAMP WITH TIME ZONE | TIMESTAMP | TEXT |
| Uuid | UUID | UUID | CHAR(36) | TEXT |
| Bytea | BINARY | BYTEA | BLOB | BLOB |
| Json | JSON | JSON | JSON | TEXT |
| Jsonb | JSON | JSONB | JSON | TEXT |

## 方言实现完整性

### ✅ 已完整实现的方言
- **H2Dialect**: 所有基础功能 + NULLS FIRST/LAST
- **PostgresDialect**: 所有基础功能 + RETURNING + ON CONFLICT + ILIKE
- **MySQLDialect**: 所有基础功能 (除RETURNING) + ON DUPLICATE KEY UPDATE
- **SQLiteDialect**: 所有基础功能 + RETURNING + ON CONFLICT (不支持 NULLS FIRST/LAST)

### ⚠️ 已知限制
1. **H2**: 不支持标准的 ON CONFLICT/ON DUPLICATE KEY UPDATE (需要使用MERGE语法，尚未实现)
2. **MySQL**: 不支持 RETURNING 子句 (需使用 LAST_INSERT_ID())
3. **SQLite**: 不支持 NULLS FIRST/LAST (会抛出异常)
4. **MySQL/SQLite**: 不支持 ILIKE (会抛出异常，需使用 LOWER() + LIKE)

## 测试覆盖现状

### ✅ 已有测试 (AstRenderSpec - 仅H2)
- SELECT: 基础查询、DISTINCT、WHERE、ORDER BY、LIMIT/OFFSET、GROUP BY、HAVING、聚合函数
- INSERT: 单行、批量
- UPDATE: 单列、多列、WHERE
- DELETE: WHERE、全表删除
- CREATE TABLE: 基础、IF NOT EXISTS
- Feature detection: 特性检测机制

### ❌ 测试缺口
1. **未测试的方言**: PostgreSQL, MySQL, SQLite (0%覆盖)
2. **未测试的表达式**:
   - IN, BETWEEN, CASE WHEN
   - 子查询 (SubqueryExpr, SubqueryFrom)
   - 一元运算符 (NOT, IS NULL, IS NOT NULL, Negative)
   - 更多二元运算符 (算术运算、字符串拼接等)
   - 函数调用 (FunctionCall)
3. **未测试的FROM子句**:
   - JOIN (INNER/LEFT/RIGHT/FULL/CROSS)
   - 子查询作为FROM
   - 表别名
4. **未测试的方言特定功能**:
   - RETURNING 子句 (PostgreSQL/SQLite)
   - ON CONFLICT (PostgreSQL/SQLite)
   - ON DUPLICATE KEY UPDATE (MySQL)
   - ILIKE 支持/不支持
   - 各方言的数据类型映射
5. **未测试的边界情况**:
   - 特性不支持时的异常处理 (canExecute)
   - 参数占位符的正确性
   - 嵌套表达式的括号处理
