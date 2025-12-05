package zio.jooq.`macro`

import scala.quoted.*

object LiftMacro {

  /**
   * Lift implementation - marks runtime values for binding.
   * The actual value is passed through, but the QueryMacro recognizes
   * lift() calls and generates DSL.value() instead of DSL.inline()
   */
  def liftImpl[T: Type](value: Expr[T])(using Quotes): Expr[T] = {
    // Simply return the value - the QueryMacro will detect lift() calls
    // in the AST and handle them appropriately
    value
  }

  /**
   * Lift collection for IN clause
   */
  def liftQueryImpl[T: Type](values: Expr[Iterable[T]])(using Quotes): Expr[Iterable[T]] = {
    // Simply return the values - handled by QueryMacro
    values
  }
}
