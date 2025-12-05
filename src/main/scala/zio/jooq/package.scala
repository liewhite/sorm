package zio

package object jooq {
  // Re-export core types
  export zio.jooq.dsl.Query
  export zio.jooq.dsl.{lift, liftQuery}
  export zio.jooq.wrapper.{JooqQuery, JooqAction, JooqActionReturning}
  export zio.jooq.codec.{Decoder, Encoder}
  export zio.jooq.annotation.{table, column, pk, index, autoIncrement}

  // Re-export DSL extension methods
  export zio.jooq.dsl.{
    filter,
    where,
    map,
    sortBy,
    orderBy,
    take,
    limit,
    drop,
    offset,
    distinct,
    insert,
    update,
    delete,
    returningGenerated
  }
}
