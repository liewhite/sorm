package sorm.query.dsl

import sorm.ast.JoinType
import sorm.codec.Decoder
import sorm.dialect.Dialect
import sorm.`macro`.QueryStepMacro

/** JoinBuilder - intermediate type for specifying JOIN condition with .on()
  *
  * Example:
  * {{{
  * query[User]
  *   .join(query[Order])        // Returns JoinBuilder
  *   .on((u, o) => u.id === o.userId)  // Returns JoinedQuery
  * }}}
  */
final class JoinBuilder[L <: Product, R <: Product](
  private[sorm] val left: TableQuery[L, ?],
  private[sorm] val right: TableQuery[R, ?],
  private[sorm] val joinType: JoinType
) {

  /** Specify JOIN condition */
  inline def on(inline condition: (L, R) => Boolean): JoinedQuery[L, R] =
    ${ QueryStepMacro.joinOnImpl[L, R]('{ this }, 'condition) }
}

object JoinBuilder {
  def apply[L <: Product, R <: Product](
    left: TableQuery[L, ?],
    right: TableQuery[R, ?],
    joinType: JoinType
  ): JoinBuilder[L, R] = new JoinBuilder(left, right, joinType)
}
