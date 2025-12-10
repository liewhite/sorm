package sorm.action

import sorm.dialect.DialectType
import sorm.`macro`.QueryStepMacro
import scala.annotation.targetName

/** Dialect-specific extension methods for InsertAction
  *
  * These extensions provide compile-time safety by restricting certain operations
  * to specific database dialects through type parameter constraints.
  *
  * The key difference from using-based approach:
  * - Type-based: IDE only shows methods that are valid for the current dialect
  * - Using-based: IDE shows all methods, compilation error on invalid usage
  *
  * Usage:
  * {{{
  * given dbContext: DbContext[DialectType.PostgreSQL] = DbContext.forPostgreSQL(ds)
  *
  * query[User].insert(user)
  *   .onConflict(_.email)  // ✅ compiles - PostgreSQL supports ON CONFLICT
  *   .doUpdate(...)
  *   .execute
  * }}}
  */
object DialectExtensions {

  /** PostgreSQL/SQLite专属：onConflict
    *
    * 只有当 InsertAction 的方言类型为 PostgreSQL 或 SQLite 时，IDE 才会显示此方法。
    * MySQL 用户的 IDE 中根本看不到这个方法。
    */
  extension [T <: Product, D <: (DialectType.PostgreSQL | DialectType.SQLite)](
    action: InsertAction[T, D]
  )
    /** Specify conflict columns for UPSERT (ON CONFLICT) - PostgreSQL/SQLite only */
    @targetName("onConflictPostgresSQLite")
    inline def onConflict(inline conflictSelector: T => Any): InsertActionWithConflict[T, D] =
      ${ QueryStepMacro.onConflictImpl[T, D]('action, 'conflictSelector) }

  /** MySQL专属：onDuplicateKeyUpdate
    *
    * 只有当 InsertAction 的方言类型为 MySQL 时，IDE 才会显示此方法。
    * PostgreSQL/SQLite 用户的 IDE 中根本看不到这个方法。
    */
  extension [T <: Product, D <: DialectType.MySQL](
    action: InsertAction[T, D]
  )
    /** ON DUPLICATE KEY UPDATE - MySQL only */
    @targetName("onDuplicateKeyUpdateMySQL")
    inline def onDuplicateKeyUpdate(inline updateExpr: T => T): InsertAction[T, D] =
      ${ QueryStepMacro.onDuplicateKeyUpdateImpl[T, D]('action, 'updateExpr) }

  /** H2专属：onConflict (H2 也支持 ON CONFLICT 语法)
    *
    * H2 从 2.0 版本开始支持 ON CONFLICT 语法。
    * 只有当 InsertAction 的方言类型为 H2 时，IDE 才会显示此方法。
    */
  extension [T <: Product, D <: DialectType.H2](
    action: InsertAction[T, D]
  )
    /** Specify conflict columns for UPSERT (ON CONFLICT) - H2 only */
    @targetName("onConflictH2")
    inline def onConflict(inline conflictSelector: T => Any): InsertActionWithConflict[T, D] =
      ${ QueryStepMacro.onConflictImpl[T, D]('action, 'conflictSelector) }

  /** PostgreSQL/SQLite/H2专属：returningGenerated
    *
    * PostgreSQL 和 SQLite (3.35.0+) 使用 RETURNING SQL 子句。
    * H2 使用 JDBC RETURN_GENERATED_KEYS 机制（不支持 RETURNING SQL 语法）。
    * MySQL 不支持此功能。
    */
  extension [T <: Product, D <: (DialectType.PostgreSQL | DialectType.SQLite | DialectType.H2)](
    action: InsertAction[T, D]
  )
    /** Return generated key field - PostgreSQL/SQLite/H2 only */
    @targetName("returningGeneratedPostgresSQLiteH2")
    inline def returningGenerated[R](inline f: T => R): InsertReturning[R] =
      ${ QueryStepMacro.returningImpl[T, D, R]('action, 'f) }
}
