import sorm.query.*
import sorm.action.*
import sorm.`macro`.{QueryStepMacro, AggregateMacro}
import sorm.dsl.SortNulls

package object sorm {
  // Re-export commonly used types for convenience

  // Annotations
  type table = annotation.table
  type column = annotation.column
  type pk = annotation.pk
  type index = annotation.index
  type autoIncrement = annotation.autoIncrement

  // DSL
  val SortNulls = dsl.SortNulls
  type Query = dsl.Query
  val Query = dsl.Query
  inline def lift[T](inline value: T): T = dsl.lift(value)
  inline def liftQuery[T](inline values: Iterable[T]): Iterable[T] = dsl.liftQuery(values)

  // Query types (when using new sorm package directly)
  type TableQuery[T] = query.TableQuery[T]
  type FilteredQuery[T] = query.FilteredQuery[T]
  type MappedQuery[T] = query.MappedQuery[T]
  type SortedQuery[T] = query.SortedQuery[T]
  type LimitedQuery[T] = query.LimitedQuery[T]
  type DistinctQuery[T] = query.DistinctQuery[T]
  type AggregateQuery[T] = query.AggregateQuery[T]
  type GroupedQuery[T, K] = query.GroupedQuery[T, K]
  type GroupedAggregateQuery[T] = query.GroupedAggregateQuery[T]

  // Action types
  type InsertAction[T] = action.InsertAction[T]
  type UpdateAction[T] = action.UpdateAction[T]
  type DeleteAction[T] = action.DeleteAction[T]
  type InsertReturning[T] = action.InsertReturning[T]

  // Connection
  type DbContext = connection.DbContext
  val DbContext = connection.DbContext
  val ConnectionPool = connection.ConnectionPool
  val Transaction = connection.Transaction
  type PoolConfig = connection.PoolConfig
  val PoolConfig = connection.PoolConfig

  // Codec
  type Decoder[T] = codec.Decoder[T]
  val Decoder = codec.Decoder
  type Encoder[T] = codec.Encoder[T]
  val Encoder = codec.Encoder
  type FieldEncoder[T] = codec.FieldEncoder[T]
  val FieldEncoder = codec.FieldEncoder

  // Dialect
  type Dialect = dialect.Dialect
  val H2Dialect = dialect.H2Dialect

  // Schema
  type TableDef = schema.TableDef
  val TableDef = schema.TableDef
  type ColumnDef = schema.ColumnDef
  val ColumnDef = schema.ColumnDef
  type SqlType = schema.SqlType
  val SqlType = schema.SqlType
  type SchemaDiff = schema.SchemaDiff
  val SchemaDiff = schema.SchemaDiff
  type MigrationResult = schema.MigrationResult
  val MigrationResult = schema.MigrationResult

  // ========== TableQuery Extensions ==========

  extension [T <: Product](q: query.TableQuery[T]) {

    inline def filter(inline p: T => Boolean): query.FilteredQuery[T] =
      ${ QueryStepMacro.filterTableImpl[T]('q, 'p) }

    inline def where(inline p: T => Boolean): query.FilteredQuery[T] =
      filter(p)

    inline def map[R](inline f: T => R): query.MappedQuery[R] =
      ${ QueryStepMacro.mapTableImpl[T, R]('q, 'f) }

    inline def sortBy[R](inline f: T => R): query.SortedQuery[T] =
      ${ QueryStepMacro.sortByTableImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.Default }) }

    inline def sortByDesc[R](inline f: T => R): query.SortedQuery[T] =
      ${ QueryStepMacro.sortByTableImpl[T, R]('q, 'f, '{ true }, '{ SortNulls.Default }) }

    inline def orderBy[R](inline f: T => R): query.SortedQuery[T] =
      sortBy(f)

    inline def orderByDesc[R](inline f: T => R): query.SortedQuery[T] =
      sortByDesc(f)

    inline def sortByNullsFirst[R](inline f: T => R): query.SortedQuery[T] =
      ${ QueryStepMacro.sortByTableImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.NullsFirst }) }

    inline def sortByNullsLast[R](inline f: T => R): query.SortedQuery[T] =
      ${ QueryStepMacro.sortByTableImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.NullsLast }) }

    inline def groupBy[K](inline f: T => K): query.GroupedQuery[T, K] =
      ${ QueryStepMacro.groupByTableImpl[T, K]('q, 'f) }

    inline def count: query.AggregateQuery[Long] =
      ${ AggregateMacro.countTableImpl[T]('q) }

    inline def sum[R](inline f: T => R): query.AggregateQuery[Option[BigDecimal]] =
      ${ AggregateMacro.sumTableImpl[T, R]('q, 'f) }

    inline def avg[R](inline f: T => R): query.AggregateQuery[Option[BigDecimal]] =
      ${ AggregateMacro.avgTableImpl[T, R]('q, 'f) }

    inline def min[R](inline f: T => R): query.AggregateQuery[Option[R]] =
      ${ AggregateMacro.minTableImpl[T, R]('q, 'f) }

    inline def max[R](inline f: T => R): query.AggregateQuery[Option[R]] =
      ${ AggregateMacro.maxTableImpl[T, R]('q, 'f) }

    inline def insert(inline value: T): action.InsertAction[T] =
      ${ QueryStepMacro.insertTableImpl[T]('q, 'value) }

    inline def insertAll(inline values: Iterable[T]): action.InsertAction[T] =
      ${ QueryStepMacro.insertAllTableImpl[T]('q, 'values) }

    inline def update(inline f: T => T): action.UpdateAction[T] =
      ${ QueryStepMacro.updateTableImpl[T]('q, 'f) }

    inline def delete: action.DeleteAction[T] =
      ${ QueryStepMacro.deleteTableImpl[T]('q) }
  }

  // ========== FilteredQuery Extensions ==========

  extension [T <: Product](q: query.FilteredQuery[T]) {

    inline def map[R](inline f: T => R): query.MappedQuery[R] =
      ${ QueryStepMacro.mapFilteredImpl[T, R]('q, 'f) }

    inline def sortBy[R](inline f: T => R): query.SortedQuery[T] =
      ${ QueryStepMacro.sortByFilteredImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.Default }) }

    inline def sortByDesc[R](inline f: T => R): query.SortedQuery[T] =
      ${ QueryStepMacro.sortByFilteredImpl[T, R]('q, 'f, '{ true }, '{ SortNulls.Default }) }

    inline def orderBy[R](inline f: T => R): query.SortedQuery[T] =
      sortBy(f)

    inline def orderByDesc[R](inline f: T => R): query.SortedQuery[T] =
      sortByDesc(f)

    inline def sortByNullsFirst[R](inline f: T => R): query.SortedQuery[T] =
      ${ QueryStepMacro.sortByFilteredImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.NullsFirst }) }

    inline def sortByNullsLast[R](inline f: T => R): query.SortedQuery[T] =
      ${ QueryStepMacro.sortByFilteredImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.NullsLast }) }

    inline def groupBy[K](inline f: T => K): query.GroupedQuery[T, K] =
      ${ QueryStepMacro.groupByFilteredImpl[T, K]('q, 'f) }

    inline def count: query.AggregateQuery[Long] =
      ${ AggregateMacro.countFilteredImpl[T]('q) }

    inline def sum[R](inline f: T => R): query.AggregateQuery[Option[BigDecimal]] =
      ${ AggregateMacro.sumFilteredImpl[T, R]('q, 'f) }

    inline def avg[R](inline f: T => R): query.AggregateQuery[Option[BigDecimal]] =
      ${ AggregateMacro.avgFilteredImpl[T, R]('q, 'f) }

    inline def min[R](inline f: T => R): query.AggregateQuery[Option[R]] =
      ${ AggregateMacro.minFilteredImpl[T, R]('q, 'f) }

    inline def max[R](inline f: T => R): query.AggregateQuery[Option[R]] =
      ${ AggregateMacro.maxFilteredImpl[T, R]('q, 'f) }

    inline def update(inline f: T => T): action.UpdateAction[T] =
      ${ QueryStepMacro.updateFilteredImpl[T]('q, 'f) }

    inline def delete: action.DeleteAction[T] =
      ${ QueryStepMacro.deleteFilteredImpl[T]('q) }
  }

  // ========== MappedQuery Extensions ==========

  extension [R](q: query.MappedQuery[R]) {

    inline def sortBy[S](inline f: R => S): query.SortedQuery[R] =
      ${ QueryStepMacro.sortByMappedImpl[R, S]('q, 'f, '{ false }, '{ SortNulls.Default }) }

    inline def sortByDesc[S](inline f: R => S): query.SortedQuery[R] =
      ${ QueryStepMacro.sortByMappedImpl[R, S]('q, 'f, '{ true }, '{ SortNulls.Default }) }

    inline def orderBy[S](inline f: R => S): query.SortedQuery[R] =
      sortBy(f)

    inline def orderByDesc[S](inline f: R => S): query.SortedQuery[R] =
      sortByDesc(f)
  }

  // ========== DistinctQuery Extensions ==========

  extension [T](q: query.DistinctQuery[T]) {

    inline def sortBy[R](inline f: T => R): query.SortedQuery[T] =
      ${ QueryStepMacro.sortByDistinctImpl[T, R]('q, 'f, '{ false }, '{ SortNulls.Default }) }

    inline def sortByDesc[R](inline f: T => R): query.SortedQuery[T] =
      ${ QueryStepMacro.sortByDistinctImpl[T, R]('q, 'f, '{ true }, '{ SortNulls.Default }) }

    inline def orderBy[R](inline f: T => R): query.SortedQuery[T] =
      sortBy(f)

    inline def orderByDesc[R](inline f: T => R): query.SortedQuery[T] =
      sortByDesc(f)
  }

  // ========== GroupedQuery Extensions ==========

  extension [T <: Product, K](q: query.GroupedQuery[T, K]) {

    /** Type-safe sum aggregation on grouped query */
    inline def sum[R](inline f: T => R): query.GroupedAggregateQuery[(K, Option[BigDecimal])] =
      ${ AggregateMacro.sumGroupedImpl[T, K, R]('q, 'f) }

    /** Type-safe avg aggregation on grouped query */
    inline def avg[R](inline f: T => R): query.GroupedAggregateQuery[(K, Option[BigDecimal])] =
      ${ AggregateMacro.avgGroupedImpl[T, K, R]('q, 'f) }

    /** Type-safe min aggregation on grouped query */
    inline def min[R](inline f: T => R): query.GroupedAggregateQuery[(K, Option[R])] =
      ${ AggregateMacro.minGroupedImpl[T, K, R]('q, 'f) }

    /** Type-safe max aggregation on grouped query */
    inline def max[R](inline f: T => R): query.GroupedAggregateQuery[(K, Option[R])] =
      ${ AggregateMacro.maxGroupedImpl[T, K, R]('q, 'f) }
  }

  // ========== InsertAction Extensions ==========

  extension [T <: Product](a: action.InsertAction[T]) {

    inline def returningGenerated[R](inline f: T => R): action.InsertReturning[R] =
      ${ QueryStepMacro.returningImpl[T, R]('a, 'f) }
  }
}
