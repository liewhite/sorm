package zio

import zio.jooq.query.*
import zio.jooq.action.*
import zio.jooq.wrapper.GroupedQuery
import zio.jooq.`macro`.QueryStepMacro
import zio.jooq.dsl.SortNulls

package object jooq {
  // Re-export core types
  export zio.jooq.dsl.Query
  export zio.jooq.dsl.{lift, liftQuery, SortNulls}

  // Re-export Query Step types
  export zio.jooq.query.{
    Executable,
    TableQuery,
    FilteredQuery,
    MappedQuery,
    SortedQuery,
    LimitedQuery,
    DistinctQuery,
    AggregateQuery
  }

  // Re-export Action types
  export zio.jooq.action.{
    InsertAction,
    InsertReturning,
    UpdateAction,
    DeleteAction
  }

  // Re-export legacy types for backward compatibility
  export zio.jooq.wrapper.{JooqQuery, JooqAction, JooqActionReturning, GroupedQuery}

  // Re-export codecs
  export zio.jooq.codec.{Decoder, Encoder}

  // Re-export annotations
  export zio.jooq.annotation.{table, column, pk, index, autoIncrement}

  // ========== TableQuery Extensions ==========

  extension [T <: Product](q: TableQuery[T]) {

    inline def filter(inline p: T => Boolean): FilteredQuery[T] =
      ${ QueryStepMacro.filterTableImpl[T]('q, 'p) }

    inline def where(inline p: T => Boolean): FilteredQuery[T] =
      filter(p)

    inline def map[R](inline f: T => R): MappedQuery[R] =
      ${ QueryStepMacro.mapTableImpl[T, R]('q, 'f) }

    inline def sortBy[R](inline f: T => R): SortedQuery[T] =
      ${ QueryStepMacro.sortByTableImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.Default }) }

    inline def sortByDesc[R](inline f: T => R): SortedQuery[T] =
      ${ QueryStepMacro.sortByTableImpl[T, R]('q, 'f, '{ true }, '{ SortNulls.Default }) }

    inline def orderBy[R](inline f: T => R): SortedQuery[T] =
      sortBy(f)

    inline def orderByDesc[R](inline f: T => R): SortedQuery[T] =
      sortByDesc(f)

    inline def sortByNullsFirst[R](inline f: T => R): SortedQuery[T] =
      ${ QueryStepMacro.sortByTableImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.NullsFirst }) }

    inline def sortByNullsLast[R](inline f: T => R): SortedQuery[T] =
      ${ QueryStepMacro.sortByTableImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.NullsLast }) }

    inline def groupBy[K](inline f: T => K): GroupedQuery[T, K] =
      ${ QueryStepMacro.groupByTableImpl[T, K]('q, 'f) }

    inline def count: AggregateQuery[Long] =
      ${ QueryStepMacro.countTableImpl[T]('q) }

    inline def sum[R](inline f: T => R): AggregateQuery[BigDecimal] =
      ${ QueryStepMacro.sumTableImpl[T, R]('q, 'f) }

    inline def avg[R](inline f: T => R): AggregateQuery[BigDecimal] =
      ${ QueryStepMacro.avgTableImpl[T, R]('q, 'f) }

    inline def min[R](inline f: T => R): AggregateQuery[R] =
      ${ QueryStepMacro.minTableImpl[T, R]('q, 'f) }

    inline def max[R](inline f: T => R): AggregateQuery[R] =
      ${ QueryStepMacro.maxTableImpl[T, R]('q, 'f) }

    inline def insert(inline value: T): InsertAction[T] =
      ${ QueryStepMacro.insertTableImpl[T]('q, 'value) }

    inline def insertAll(inline values: Iterable[T]): InsertAction[T] =
      ${ QueryStepMacro.insertAllTableImpl[T]('q, 'values) }

    inline def update(inline f: T => T): UpdateAction[T] =
      ${ QueryStepMacro.updateTableImpl[T]('q, 'f) }

    inline def delete: DeleteAction[T] =
      ${ QueryStepMacro.deleteTableImpl[T]('q) }
  }

  // ========== FilteredQuery Extensions ==========

  extension [T <: Product](q: FilteredQuery[T]) {

    inline def map[R](inline f: T => R): MappedQuery[R] =
      ${ QueryStepMacro.mapFilteredImpl[T, R]('q, 'f) }

    inline def sortBy[R](inline f: T => R): SortedQuery[T] =
      ${ QueryStepMacro.sortByFilteredImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.Default }) }

    inline def sortByDesc[R](inline f: T => R): SortedQuery[T] =
      ${ QueryStepMacro.sortByFilteredImpl[T, R]('q, 'f, '{ true }, '{ SortNulls.Default }) }

    inline def orderBy[R](inline f: T => R): SortedQuery[T] =
      sortBy(f)

    inline def orderByDesc[R](inline f: T => R): SortedQuery[T] =
      sortByDesc(f)

    inline def sortByNullsFirst[R](inline f: T => R): SortedQuery[T] =
      ${ QueryStepMacro.sortByFilteredImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.NullsFirst }) }

    inline def sortByNullsLast[R](inline f: T => R): SortedQuery[T] =
      ${ QueryStepMacro.sortByFilteredImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.NullsLast }) }

    inline def groupBy[K](inline f: T => K): GroupedQuery[T, K] =
      ${ QueryStepMacro.groupByFilteredImpl[T, K]('q, 'f) }

    inline def count: AggregateQuery[Long] =
      ${ QueryStepMacro.countFilteredImpl[T]('q) }

    inline def sum[R](inline f: T => R): AggregateQuery[BigDecimal] =
      ${ QueryStepMacro.sumFilteredImpl[T, R]('q, 'f) }

    inline def avg[R](inline f: T => R): AggregateQuery[BigDecimal] =
      ${ QueryStepMacro.avgFilteredImpl[T, R]('q, 'f) }

    inline def min[R](inline f: T => R): AggregateQuery[R] =
      ${ QueryStepMacro.minFilteredImpl[T, R]('q, 'f) }

    inline def max[R](inline f: T => R): AggregateQuery[R] =
      ${ QueryStepMacro.maxFilteredImpl[T, R]('q, 'f) }

    inline def update(inline f: T => T): UpdateAction[T] =
      ${ QueryStepMacro.updateFilteredImpl[T]('q, 'f) }

    inline def delete: DeleteAction[T] =
      ${ QueryStepMacro.deleteFilteredImpl[T]('q) }
  }

  // ========== MappedQuery Extensions ==========

  extension [R](q: MappedQuery[R]) {

    inline def sortBy[S](inline f: R => S): SortedQuery[R] =
      ${ QueryStepMacro.sortByMappedImpl[R, S]('q, 'f, '{ false }, '{ SortNulls.Default }) }

    inline def sortByDesc[S](inline f: R => S): SortedQuery[R] =
      ${ QueryStepMacro.sortByMappedImpl[R, S]('q, 'f, '{ true }, '{ SortNulls.Default }) }

    inline def orderBy[S](inline f: R => S): SortedQuery[R] =
      sortBy(f)

    inline def orderByDesc[S](inline f: R => S): SortedQuery[R] =
      sortByDesc(f)
  }

  // ========== DistinctQuery Extensions ==========

  extension [T](q: DistinctQuery[T]) {

    inline def sortBy[R](inline f: T => R): SortedQuery[T] =
      ${ QueryStepMacro.sortByDistinctImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.Default }) }

    inline def sortByDesc[R](inline f: T => R): SortedQuery[T] =
      ${ QueryStepMacro.sortByDistinctImpl[T, R]('q, 'f, '{ true }, '{ SortNulls.Default }) }

    inline def orderBy[R](inline f: T => R): SortedQuery[T] =
      sortBy(f)

    inline def orderByDesc[R](inline f: T => R): SortedQuery[T] =
      sortByDesc(f)
  }

  // ========== InsertAction Extensions ==========

  extension [T <: Product](a: InsertAction[T]) {

    inline def returningGenerated[R](inline f: T => R): InsertReturning[R] =
      ${ QueryStepMacro.returningImpl[T, R]('a, 'f) }
  }
}
