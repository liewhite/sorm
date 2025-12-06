package zio.jooq.dsl

import zio.jooq.wrapper.{JooqQuery, JooqAction, JooqActionReturning, GroupedQuery}
import zio.jooq.`macro`.{QueryMacro, ActionMacro, LiftMacro}
import zio.jooq.codec.Decoder
import zio.jooq.context.DbContext
import zio.ZIO
import javax.sql.DataSource
import java.sql.SQLException

/** Sort nulls handling */
enum SortNulls {
  case Default     // Use database default
  case NullsFirst  // NULLS FIRST
  case NullsLast   // NULLS LAST
}

/** Query DSL extension methods */
extension [T <: Product](inline q: JooqQuery[T]) {

  /** Filter query results */
  inline def filter(inline p: T => Boolean): JooqQuery[T] =
    ${ QueryMacro.filterImpl[T]('q, 'p) }

  /** Alias for filter */
  inline def where(inline p: T => Boolean): JooqQuery[T] =
    ${ QueryMacro.filterImpl[T]('q, 'p) }

  /** Project to different type */
  inline def map[R](inline f: T => R)(using Decoder[R]): JooqQuery[R] =
    ${ QueryMacro.mapImpl[T, R]('q, 'f) }

  /** Sort by field (ascending) */
  inline def sortBy[R](inline f: T => R): JooqQuery[T] =
    ${ QueryMacro.sortByImpl[T, R]('q, 'f, '{false}, '{SortNulls.Default}) }

  /** Sort by field (descending) */
  inline def sortByDesc[R](inline f: T => R): JooqQuery[T] =
    ${ QueryMacro.sortByImpl[T, R]('q, 'f, '{true}, '{SortNulls.Default}) }

  /** Sort by field with NULLS FIRST (ascending) */
  inline def sortByNullsFirst[R](inline f: T => R): JooqQuery[T] =
    ${ QueryMacro.sortByImpl[T, R]('q, 'f, '{false}, '{SortNulls.NullsFirst}) }

  /** Sort by field with NULLS LAST (ascending) */
  inline def sortByNullsLast[R](inline f: T => R): JooqQuery[T] =
    ${ QueryMacro.sortByImpl[T, R]('q, 'f, '{false}, '{SortNulls.NullsLast}) }

  /** Sort by field descending with NULLS FIRST */
  inline def sortByDescNullsFirst[R](inline f: T => R): JooqQuery[T] =
    ${ QueryMacro.sortByImpl[T, R]('q, 'f, '{true}, '{SortNulls.NullsFirst}) }

  /** Sort by field descending with NULLS LAST */
  inline def sortByDescNullsLast[R](inline f: T => R): JooqQuery[T] =
    ${ QueryMacro.sortByImpl[T, R]('q, 'f, '{true}, '{SortNulls.NullsLast}) }

  /** Alias for sortBy */
  inline def orderBy[R](inline f: T => R): JooqQuery[T] =
    ${ QueryMacro.sortByImpl[T, R]('q, 'f, '{false}, '{SortNulls.Default}) }

  /** Alias for sortByDesc */
  inline def orderByDesc[R](inline f: T => R): JooqQuery[T] =
    ${ QueryMacro.sortByImpl[T, R]('q, 'f, '{true}, '{SortNulls.Default}) }

  /** Limit results */
  inline def take(inline n: Int): JooqQuery[T] =
    ${ QueryMacro.takeImpl[T]('q, 'n) }

  /** Alias for take */
  inline def limit(inline n: Int): JooqQuery[T] =
    ${ QueryMacro.takeImpl[T]('q, 'n) }

  /** Skip results */
  inline def drop(inline n: Int): JooqQuery[T] =
    ${ QueryMacro.dropImpl[T]('q, 'n) }

  /** Alias for drop */
  inline def offset(inline n: Int): JooqQuery[T] =
    ${ QueryMacro.dropImpl[T]('q, 'n) }

  /** Remove duplicates */
  inline def distinct: JooqQuery[T] =
    ${ QueryMacro.distinctImpl[T]('q) }

  // ========== Aggregate Methods ==========

  /** Count all records */
  inline def count: ZIO[DbContext, SQLException, Long] =
    ${ QueryMacro.countImpl[T]('q) }

  /** Sum of a field */
  inline def sum[R](inline f: T => R): ZIO[DbContext, SQLException, BigDecimal] =
    ${ QueryMacro.sumImpl[T, R]('q, 'f) }

  /** Average of a field */
  inline def avg[R](inline f: T => R): ZIO[DbContext, SQLException, BigDecimal] =
    ${ QueryMacro.avgImpl[T, R]('q, 'f) }

  /** Minimum value of a field */
  inline def min[R](inline f: T => R)(using Decoder[R]): ZIO[DbContext, SQLException, R] =
    ${ QueryMacro.minImpl[T, R]('q, 'f) }

  /** Maximum value of a field */
  inline def max[R](inline f: T => R)(using Decoder[R]): ZIO[DbContext, SQLException, R] =
    ${ QueryMacro.maxImpl[T, R]('q, 'f) }

  /** Group by a field */
  inline def groupBy[K](inline f: T => K)(using Decoder[K]): GroupedQuery[T, K] =
    ${ QueryMacro.groupByImpl[T, K]('q, 'f) }

  // ========== Write Operations ==========

  /** Insert a record */
  inline def insert(inline value: T): JooqAction[T] =
    ${ ActionMacro.insertImpl[T]('q, 'value) }

  /** Batch insert - single SQL with multiple VALUES
    *
    * Example:
    * {{{
    * query[User].insertAll(List(user1, user2, user3))
    * // => INSERT INTO users (name, age) VALUES ('a', 1), ('b', 2), ('c', 3)
    * }}}
    */
  inline def insertAll(inline values: Iterable[T]): JooqAction[T] =
    ${ ActionMacro.insertAllImpl[T]('q, 'values) }

  /** Upsert - INSERT ... ON CONFLICT DO UPDATE
    *
    * Example:
    * {{{
    * query[User].upsert(user)(_.id)(_.name, _.age)
    * // PostgreSQL: INSERT INTO users (...) VALUES (...) ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name
    * }}}
    */
  inline def upsert[K](inline value: T)(inline conflictKeys: T => K)(inline updateFields: (T => Any)*): JooqAction[T] =
    ${ ActionMacro.upsertImpl[T, K]('q, 'value, 'conflictKeys, 'updateFields) }

  /** Batch upsert - INSERT multiple VALUES ... ON CONFLICT DO UPDATE
    *
    * Example:
    * {{{
    * query[User].upsertAll(users)(_.id)(_.name, _.age)
    * }}}
    */
  inline def upsertAll[K](inline values: Iterable[T])(inline conflictKeys: T => K)(inline updateFields: (T => Any)*): JooqAction[T] =
    ${ ActionMacro.upsertAllImpl[T, K]('q, 'values, 'conflictKeys, 'updateFields) }

  /** Update records matching the query using copy syntax
    *
    * Example:
    * {{{
    * query[User].filter(_.id == 1).update(u => u.copy(name = "newName", age = 30))
    * // => UPDATE users SET name = 'newName', age = 30 WHERE id = 1
    * }}}
    */
  inline def update(inline f: T => T): JooqAction[T] =
    ${ ActionMacro.updateImpl[T]('q, 'f) }

  /** Delete records matching the query */
  inline def delete: JooqAction[T] =
    ${ ActionMacro.deleteImpl[T]('q) }
}

/** Action DSL extension methods */
extension [T <: Product](inline a: JooqAction[T]) {

  /** Return generated field after insert */
  inline def returningGenerated[R](inline f: T => R)(using Decoder[R]): JooqActionReturning[R] =
    ${ ActionMacro.returningImpl[T, R]('a, 'f) }
}

/** Bind runtime value to query */
inline def lift[T](inline value: T): T = ${ LiftMacro.liftImpl[T]('value) }

/** Bind collection to query (for IN clause) */
inline def liftQuery[T](inline values: Iterable[T]): Iterable[T] =
  ${ LiftMacro.liftQueryImpl[T]('values) }
