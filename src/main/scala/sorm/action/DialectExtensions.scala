package sorm.action

import sorm.dialect.DialectType
import sorm.connection.DbContext
import sorm.`macro`.QueryStepMacro
import scala.annotation.targetName

/** Dialect-specific extension methods for InsertAction
  *
  * These extensions provide compile-time safety by restricting certain operations
  * to specific database dialects through implicit DbContext evidence.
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
    * 只有当作用域内有 DbContext[PostgreSQL | SQLite] 时，才能使用此方法。
    * MySQL 用户会得到编译错误："No given instance of type DbContext[PostgreSQL | SQLite]"
    */
  extension [T <: Product](action: InsertAction[T])
    /** Specify conflict columns for UPSERT (ON CONFLICT) - PostgreSQL/SQLite only */
    @targetName("onConflictPostgresSQLite")
    inline def onConflict(inline conflictSelector: T => Any)(using DbContext[DialectType.PostgreSQL | DialectType.SQLite]): InsertActionWithConflict[T] =
      ${ QueryStepMacro.onConflictImpl[T]('action, 'conflictSelector) }

  /** MySQL专属：onDuplicateKeyUpdate
    *
    * 只有当作用域内有 DbContext[MySQL] 时，才能使用此方法。
    * PostgreSQL/SQLite 用户会得到编译错误："No given instance of type DbContext[MySQL]"
    */
  extension [T <: Product](action: InsertAction[T])
    /** ON DUPLICATE KEY UPDATE - MySQL only */
    @targetName("onDuplicateKeyUpdateMySQL")
    inline def onDuplicateKeyUpdate(inline updateExpr: T => T)(using DbContext[DialectType.MySQL]): InsertAction[T] =
      ${ QueryStepMacro.onDuplicateKeyUpdateImpl[T]('action, 'updateExpr) }

  /** H2专属：onConflict (H2 也支持 ON CONFLICT 语法)
    *
    * H2 从 2.0 版本开始支持 ON CONFLICT 语法。
    */
  extension [T <: Product](action: InsertAction[T])
    /** Specify conflict columns for UPSERT (ON CONFLICT) - H2 only */
    @targetName("onConflictH2")
    inline def onConflict_h2(inline conflictSelector: T => Any)(using DbContext[DialectType.H2]): InsertActionWithConflict[T] =
      ${ QueryStepMacro.onConflictImpl[T]('action, 'conflictSelector) }
}
