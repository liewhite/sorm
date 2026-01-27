package sorm.query.dsl

/** Sort nulls handling */
enum SortNulls {
  case Default     // Use database default
  case NullsFirst  // NULLS FIRST
  case NullsLast   // NULLS LAST
}
