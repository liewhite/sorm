package sorm.ast

/** 方言特性标记
  *
  * 用于标识 SQL 语句需要哪些方言特定功能，
  * 以及某个方言支持哪些功能。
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

  /** INSERT ... ON CONFLICT (PostgreSQL) / ON DUPLICATE KEY (MySQL) */
  case Upsert

  /** 窗口函数 OVER (PARTITION BY ...) */
  case WindowFunctions

  /** CTE: WITH ... AS */
  case CTE

  /** SERIAL/BIGSERIAL 自增类型 (PostgreSQL) */
  case SerialType

  /** AUTO_INCREMENT (MySQL/H2) */
  case AutoIncrement

  /** JSON 操作符 */
  case JsonOperators
