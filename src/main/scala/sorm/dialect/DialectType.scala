package sorm.dialect

/** Dialect type markers for compile-time type safety
  *
  * These are phantom types (zero runtime cost) used to track which dialect
  * is being used at compile time, enabling dialect-specific APIs.
  *
  * Example:
  * {{{
  * given ctx: DbContext[DialectType.MySQL] = DbContext.forMySQL(dataSource)
  *
  * query[User].insert(user)
  *   .onDuplicateKeyUpdate(...)  // ✅ Available for MySQL
  *   .execute
  *
  * query[User].insert(user)
  *   .onConflict(...)  // ❌ Compile error: not available for MySQL
  *   .execute
  * }}}
  */
sealed trait DialectType

object DialectType {
  /** MySQL dialect type marker */
  sealed trait MySQL extends DialectType

  /** PostgreSQL dialect type marker */
  sealed trait PostgreSQL extends DialectType

  /** H2 dialect type marker */
  sealed trait H2 extends DialectType

  /** SQLite dialect type marker */
  sealed trait SQLite extends DialectType

  /** Type-erased dialect (for backward compatibility and dynamic configuration)
    *
    * When using this type, all dialect-specific methods are available but
    * checked at runtime instead of compile time.
    */
  sealed trait Unknown extends DialectType
}
