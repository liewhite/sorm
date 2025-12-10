package sorm.ast

/** 方言特性标记
  *
  * 用于标识 SQL 语句需要哪些方言特定功能，
  * 以及某个方言支持哪些功能。
  *
  * ⚠️ 只有在 AST 中已实现的功能才应该在这里列出。
  *    未实现的功能不应该被标记为"支持"。
  */
enum Feature:
  /** INSERT/UPDATE/DELETE ... RETURNING */
  case Returning

  /** ORDER BY ... NULLS FIRST/LAST */
  case NullsFirstLast

  /** LIMIT ... OFFSET */
  case LimitOffset

  /** SELECT TOP N (SQL Server 风格) */
  case TopN

  /** SERIAL/BIGSERIAL 自增类型 (PostgreSQL) */
  case SerialType

  /** AUTO_INCREMENT (MySQL/H2) */
  case AutoIncrement

  // ========== UPSERT 相关特性 ==========

  /** INSERT ... ON CONFLICT ... DO UPDATE (PostgreSQL/SQLite) */
  case OnConflictDoUpdate

  /** INSERT ... ON CONFLICT ... DO NOTHING (PostgreSQL/SQLite) */
  case OnConflictDoNothing

  /** INSERT ... ON DUPLICATE KEY UPDATE (MySQL) */
  case OnDuplicateKeyUpdate

  // ========== 以下功能暂未实现，移除标识 ==========
  // TODO: 实现后重新添加

  // /** 窗口函数 OVER (PARTITION BY ...) */
  // case WindowFunctions

  // /** CTE: WITH ... AS */
  // case CTE

  // /** JSON 操作符 */
  // case JsonOperators
