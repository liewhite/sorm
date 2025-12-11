package sorm.action

import sorm.dialect.{Dialect, H2Dialect, MySQLDialect, PostgresDialect, SQLiteDialect}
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
  * val ctx = DbContext(ds, PostgresDialect)
  *
  * query[User].insert(user)
  *   .onConflict(_.email)  // ✅ compiles - PostgreSQL supports ON CONFLICT
  *   .doUpdate(...)
  *   .execute
  * }}}
  */
object DialectExtensions {

  /** PostgreSQL专属：onConflict */
  extension [T <: Product](action: InsertAction[T, PostgresDialect.type])
    /** Specify conflict columns for UPSERT (ON CONFLICT) - PostgreSQL only */
    @targetName("onConflictPostgres")
    inline def onConflict(inline conflictSelector: T => Any): InsertActionWithConflict[T, PostgresDialect.type] =
      ${ QueryStepMacro.onConflictImpl[T, PostgresDialect.type]('action, 'conflictSelector) }

  /** SQLite专属：onConflict */
  extension [T <: Product](action: InsertAction[T, SQLiteDialect.type])
    /** Specify conflict columns for UPSERT (ON CONFLICT) - SQLite only */
    @targetName("onConflictSQLite")
    inline def onConflict(inline conflictSelector: T => Any): InsertActionWithConflict[T, SQLiteDialect.type] =
      ${ QueryStepMacro.onConflictImpl[T, SQLiteDialect.type]('action, 'conflictSelector) }

  /** MySQL专属：onDuplicateKeyUpdate
    *
    * 只有当 InsertAction 的方言类型为 MySQL 时，IDE 才会显示此方法。
    * PostgreSQL/SQLite 用户的 IDE 中根本看不到这个方法。
    */
  extension [T <: Product](action: InsertAction[T, MySQLDialect.type])
    /** ON DUPLICATE KEY UPDATE - MySQL only */
    @targetName("onDuplicateKeyUpdateMySQL")
    inline def onDuplicateKeyUpdate(inline updateExpr: T => T): InsertAction[T, MySQLDialect.type] =
      ${ QueryStepMacro.onDuplicateKeyUpdateImpl[T, MySQLDialect.type]('action, 'updateExpr) }

  /** H2专属：onConflict (H2 也支持 ON CONFLICT 语法)
    *
    * H2 从 2.0 版本开始支持 ON CONFLICT 语法。
    * 只有当 InsertAction 的方言类型为 H2 时，IDE 才会显示此方法。
    */
  extension [T <: Product](action: InsertAction[T, H2Dialect.type])
    /** Specify conflict columns for UPSERT (ON CONFLICT) - H2 only */
    @targetName("onConflictH2")
    inline def onConflict(inline conflictSelector: T => Any): InsertActionWithConflict[T, H2Dialect.type] =
      ${ QueryStepMacro.onConflictImpl[T, H2Dialect.type]('action, 'conflictSelector) }

  /** PostgreSQL专属：returningGenerated */
  extension [T <: Product](action: InsertAction[T, PostgresDialect.type])
    /** Return generated key field - PostgreSQL only */
    @targetName("returningGeneratedPostgres")
    inline def returningGenerated[R](inline f: T => R): InsertReturning[R] =
      ${ QueryStepMacro.returningImpl[T, PostgresDialect.type, R]('action, 'f) }

  /** SQLite专属：returningGenerated */
  extension [T <: Product](action: InsertAction[T, SQLiteDialect.type])
    /** Return generated key field - SQLite only */
    @targetName("returningGeneratedSQLite")
    inline def returningGenerated[R](inline f: T => R): InsertReturning[R] =
      ${ QueryStepMacro.returningImpl[T, SQLiteDialect.type, R]('action, 'f) }

  /** H2专属：returningGenerated */
  extension [T <: Product](action: InsertAction[T, H2Dialect.type])
    /** Return generated key field - H2 only */
    @targetName("returningGeneratedH2")
    inline def returningGenerated[R](inline f: T => R): InsertReturning[R] =
      ${ QueryStepMacro.returningImpl[T, H2Dialect.type, R]('action, 'f) }
}
