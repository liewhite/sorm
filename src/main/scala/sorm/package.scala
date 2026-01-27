package object sorm {
  // Re-export commonly used types for convenience

  // Annotations
  type table = annotation.table
  type column = annotation.column
  type pk = annotation.pk
  type index = annotation.index
  type autoIncrement = annotation.autoIncrement

  // DSL
  val SortNulls = query.dsl.SortNulls
  // Note: Query[D] is not aliased due to type parameter
  val Query = query.Query

  // Dialect-specific extension methods
  export action.DialectExtensions.{onConflict, onDuplicateKeyUpdate, returningGenerated}

  // Execute type class - unified execution interface
  export query.Execute.{given, *}

  // Query types (now in query.dsl subpackage)
  type TableQuery[T <: Product, D <: dialect.Dialect] = query.dsl.TableQuery[T, D]
  type FilteredQuery[T <: Product] = query.dsl.FilteredQuery[T]
  type MappedQuery[T] = query.dsl.MappedQuery[T]
  type SortedQuery[T] = query.dsl.SortedQuery[T]
  type LimitedQuery[T] = query.dsl.LimitedQuery[T]
  type DistinctQuery[T] = query.dsl.DistinctQuery[T]
  type AggregateQuery[T] = query.dsl.AggregateQuery[T]
  type GroupedQuery[T <: Product, K] = query.dsl.GroupedQuery[T, K]
  type GroupedAggregateQuery[T] = query.dsl.GroupedAggregateQuery[T]
  type RawQuery[T] = query.dsl.RawQuery[T]
  type JoinedQuery[L <: Product, R <: Product] = query.dsl.JoinedQuery[L, R]
  type JoinBuilder[L <: Product, R <: Product] = query.dsl.JoinBuilder[L, R]

  // Action types
  // Note: InsertAction[T, D] is not aliased due to two type parameters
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
  val MySQLDialect = dialect.MySQLDialect
  val PostgresDialect = dialect.PostgresDialect
  val SQLiteDialect = dialect.SQLiteDialect

  // Schema
  type TableDef = schema.TableDef
  val TableDef = schema.TableDef
  type ColumnDef = schema.ColumnDef
  val ColumnDef = schema.ColumnDef
  type DataType = ast.DataType  // Unified type system - DataType is used everywhere
  val DataType = ast.DataType
  type SchemaDiff = schema.SchemaDiff
  val SchemaDiff = schema.SchemaDiff
  type MigrationResult = schema.MigrationResult
  val MigrationResult = schema.MigrationResult
}
