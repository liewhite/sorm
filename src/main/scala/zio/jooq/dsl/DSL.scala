package zio.jooq.dsl

import zio.jooq.`macro`.LiftMacro

/** Sort nulls handling */
enum SortNulls {
  case Default     // Use database default
  case NullsFirst  // NULLS FIRST
  case NullsLast   // NULLS LAST
}

/** Bind runtime value to query */
inline def lift[T](inline value: T): T = ${ LiftMacro.liftImpl[T]('value) }

/** Bind collection to query (for IN clause) */
inline def liftQuery[T](inline values: Iterable[T]): Iterable[T] =
  ${ LiftMacro.liftQueryImpl[T]('values) }
