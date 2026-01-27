# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

Sorm (Scala ORM) is a type-safe database access library for Scala 3 that uses macros and type classes to achieve compile-time SQL safety. It follows a layered architecture with pure AST representation, dialect-based SQL rendering, and ZIO integration for effect management.

## Build Commands

```bash
# Compile
sbt compile

# Run all tests
sbt test

# Run a single test class
sbt "testOnly sorm.unit.CodecSpec"

# Run tests matching a pattern
sbt "testOnly *DialectSpec*"

# REPL with project classpath
sbt console

# Generate documentation
sbt doc
```

## Architecture

The data flow is: **User DSL → Query Types → AST → Dialect → SQL → Executor → Codec → Result**

### Core Layers

1. **AST (`sorm.ast`)**: Pure data structures representing SQL syntax trees
   - `Statement`: SelectStmt, InsertStmt, UpdateStmt, DeleteStmt, CreateTableStmt
   - `ValueExpr`: ColumnRef, Literal, BinaryOp, AggregateExpr
   - No business logic, only ADT definitions

2. **Dialect (`sorm.dialect`)**: AST → SQL string rendering
   - `Dialect` trait with `render(stmt: Statement): RenderedSQL`
   - Implementations: H2Dialect, PostgresDialect, MySQLDialect, SQLiteDialect
   - `RenderedSQL` contains SQL string + params (prevents SQL injection)

3. **Codec (`sorm.codec`)**: Scala ↔ JDBC type conversion
   - `Decoder[T]`: ResultSet → Scala type (with `arity` for tuples)
   - `Encoder[T]`: Scala type → JDBC params
   - Macro-derived for case classes

4. **Query (`sorm.query`)**: Type-safe query builder
   - Type hierarchy: TableQuery → FilteredQuery → MappedQuery → SortedQuery → LimitedQuery
   - `Executable[T]` trait provides unified execution interface
   - `Aggregatable` type class handles polymorphic aggregation

5. **Macro (`sorm.macro`)**: Compile-time code generation
   - `QueryStepMacro`: query[T], filter, map, sortBy, groupBy
   - `AggregateMacro`: count, sum, avg, min, max
   - Macros only extract metadata; runtime logic stays in regular code

6. **QueryExecutor (`sorm.query.QueryExecutor`)**: Unified SQL execution
   - Handles PreparedStatement, parameter binding, result decoding
   - Resource-safe (auto-closes statements/results)

## Key Design Principles

- **Compile-time safety**: All SQL errors caught at compile time
- **Zero runtime reflection**: Macros extract metadata at compile time
- **Type class polymorphism**: Use Aggregatable, Decoder, Encoder - avoid if/else dispatch
- **AST purity**: AST layer has no logic, only data
- **Dialect independence**: Business logic never depends on specific dialects

## Test Architecture

Tests follow orthogonal design - dimensions are tested independently:

```
src/test/scala/sorm/
├── unit/           # Pure unit tests (no database)
│   ├── DslToAstSpec.scala      # Query → AST
│   ├── AstToDialectSpec.scala  # AST → SQL (all dialects)
│   ├── CodecSpec.scala         # Type encoding/decoding
│   ├── SchemaDiffSpec.scala    # Schema change detection
│   └── ConnectionConfigSpec.scala
└── integration/    # H2 execution tests
```

Run tests by layer:
```bash
sbt "testOnly sorm.unit.*"      # Unit tests only
sbt "testOnly *Spec"            # All tests
```

## Common Patterns

### Adding a new query operation
1. Add AST node in `sorm.ast` if needed
2. Add render logic in each Dialect
3. Create query type in `sorm.query`
4. Add macro in `sorm.macro.QueryStepMacro`

### Adding a new codec type
1. Add `given Decoder[T]` in `sorm.codec.Decoder`
2. Add `given Encoder[T]` in `sorm.codec.Encoder`
3. Test in `CodecSpec`

### Adding a new dialect
1. Implement `Dialect` trait in `sorm.dialect`
2. Add tests in `AstToDialectSpec`

## Dependencies

- Scala 3.7.4
- ZIO 2.x (effect management)
- HikariCP (connection pooling)
- H2, MySQL drivers
