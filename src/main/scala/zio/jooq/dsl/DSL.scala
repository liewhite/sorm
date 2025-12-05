package zio.jooq.dsl

import zio.jooq.wrapper.{JooqQuery, JooqAction, JooqActionReturning}
import zio.jooq.`macro`.{QueryMacro, ActionMacro, LiftMacro}
import zio.jooq.codec.Decoder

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

  /** Sort by field */
  inline def sortBy[R](inline f: T => R): JooqQuery[T] =
    ${ QueryMacro.sortByImpl[T, R]('q, 'f) }

  /** Alias for sortBy */
  inline def orderBy[R](inline f: T => R): JooqQuery[T] =
    ${ QueryMacro.sortByImpl[T, R]('q, 'f) }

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

  /** Insert a record */
  inline def insert(inline value: T): JooqAction[T] =
    ${ ActionMacro.insertImpl[T]('q, 'value) }

  /** Update records matching the query */
  inline def update(inline f: T => (Any, Any)): JooqAction[T] =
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
