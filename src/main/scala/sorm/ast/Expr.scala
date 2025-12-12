package sorm.ast

/** SQL 值表达式 AST */
sealed trait ValueExpr

/** 列引用 */
case class ColumnRef(
  name: String,
  table: Option[String] = None
) extends ValueExpr

/** 字面量值 (类型安全) */
case class Literal(value: SqlParam) extends ValueExpr

/** 二元运算 */
case class BinaryOp(
  left: ValueExpr,
  op: BinaryOperator,
  right: ValueExpr
) extends ValueExpr

/** 一元运算 */
case class UnaryOp(
  op: UnaryOperator,
  expr: ValueExpr
) extends ValueExpr

/** 聚合函数 */
sealed trait AggregateExpr extends ValueExpr

case class Count(
  expr: Option[ValueExpr] = None,
  distinct: Boolean = false
) extends AggregateExpr

case class Sum(expr: ValueExpr) extends AggregateExpr
case class Avg(expr: ValueExpr) extends AggregateExpr
case class Min(expr: ValueExpr) extends AggregateExpr
case class Max(expr: ValueExpr) extends AggregateExpr

/** 函数调用 */
case class FunctionCall(
  name: String,
  args: List[ValueExpr]
) extends ValueExpr

/** IN 表达式 */
case class InExpr(
  expr: ValueExpr,
  values: List[ValueExpr]
) extends ValueExpr

/** BETWEEN 表达式 */
case class BetweenExpr(
  expr: ValueExpr,
  low: ValueExpr,
  high: ValueExpr
) extends ValueExpr

/** CASE WHEN 表达式 */
case class CaseExpr(
  whenClauses: List[(ValueExpr, ValueExpr)],
  elseClause: Option[ValueExpr]
) extends ValueExpr

/** 子查询作为值 (引用 Statement 中的 SelectStmt) */
case class SubqueryExpr(
  query: sorm.ast.SelectStmt
) extends ValueExpr

/** 二元运算符 */
enum BinaryOperator:
  // 比较
  case Eq, Ne, Lt, Le, Gt, Ge
  // 逻辑
  case And, Or
  // 算术
  case Add, Sub, Mul, Div, Mod
  // 字符串
  case Like, ILike
  // 其他
  case Concat

/** 一元运算符 */
enum UnaryOperator:
  case Not
  case IsNull
  case IsNotNull
  case Negative
