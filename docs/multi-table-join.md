# 多表 JOIN 使用指南

## 当前支持

### 2个表的JOIN（完全支持）

```scala
// User JOIN Order
query[User]
  .join(query[Order])
  .on((u, o) => u.id == o.userId)
  .execute  // ZIO[DbContext, SQLException, List[(User, Order)]]
```

**支持的操作**:
- ✅ `join` / `leftJoin` / `rightJoin`
- ✅ `.on((l, r) => condition)` - JOIN条件
- ✅ `.filter((l, r) => condition)` - WHERE子句
- ✅ `.map((l, r) => projection)` - SELECT投影
- ✅ `.sortBy((l, r) => field)` - ORDER BY
- ✅ `.take(n)` / `.drop(n)` - LIMIT/OFFSET

---

## 3个或更多表的JOIN

### 方案A：嵌套 JOIN（推荐用于简单场景）

当前实现支持通过嵌套实现多表JOIN：

```scala
// User -> Order -> Product (3个表)
val results = query[User]
  .join(query[Order])
  .on((u, o) => u.id == o.userId)
  .join(query[Product])  // 继续JOIN第三个表
  .on((joined, p) => joined._2.productId == p.id)
  .execute  // List[((User, Order), Product)]

// 访问结果
results.foreach { case ((user, order), product) =>
  println(s"${user.name} bought ${product.name} for ${order.total}")
}

// 4个表：User -> Order -> Product -> Category
val results4 = query[User]
  .join(query[Order])
  .on((u, o) => u.id == o.userId)
  .join(query[Product])
  .on((uo, p) => uo._2.productId == p.id)
  .join(query[Category])
  .on((uop, c) => uop._2.categoryId == c.id)
  .execute  // List[(((User, Order), Product), Category)]
```

**优点**:
- ✅ 类型安全，编译时检查
- ✅ 可以无限嵌套
- ✅ 无需额外实现

**缺点**:
- ⚠️ 结果类型嵌套：`((User, Order), Product)` 而非 `(User, Order, Product)`
- ⚠️ 访问需要嵌套解构：`joined._1._1` (User), `joined._1._2` (Order), `joined._2` (Product)
- ⚠️ Lambda 参数是嵌套的：`(joined, p)` 而非 `(u, o, p)`

**实用技巧**：
```scala
// 使用 map 扁平化结果
query[User]
  .join(query[Order])
  .on((u, o) => u.id == o.userId)
  .join(query[Product])
  .on((joined, p) => joined._2.productId == p.id)
  .map { case ((u, o), p) => (u, o, p) }  // 扁平化为 (User, Order, Product)
  .execute  // List[(User, Order, Product)]

// 或者投影到自定义类型
case class UserOrderProduct(
  userName: String,
  orderTotal: BigDecimal,
  productName: String
)

query[User]
  .join(query[Order])
  .on((u, o) => u.id == o.userId)
  .join(query[Product])
  .on((joined, p) => joined._2.productId == p.id)
  .map { case ((u, o), p) =>
    (u.name, o.total, p.name)
  }
  .execute  // List[(String, BigDecimal, String)]
```

### 方案B：Raw SQL（推荐用于复杂场景）

对于复杂的多表JOIN（5个表以上，或涉及子查询），直接使用Raw SQL更清晰：

```scala
case class UserOrderSummary(
  userName: String,
  orderCount: Long,
  totalSpent: BigDecimal
)

query.raw[UserOrderSummary](
  """
  SELECT
    u.USER_NAME,
    COUNT(o.ORDER_ID) as order_count,
    SUM(o.TOTAL) as total_spent
  FROM USERS u
  LEFT JOIN ORDERS o ON u.USER_ID = o.USER_ID
  LEFT JOIN PRODUCTS p ON o.PRODUCT_ID = p.PRODUCT_ID
  WHERE p.CATEGORY = ?
  GROUP BY u.USER_NAME
  HAVING SUM(o.TOTAL) > ?
  """,
  List("Electronics", 1000)
).execute
```

**优点**:
- ✅ 完全控制SQL
- ✅ 支持任意复杂的JOIN、子查询、CTE
- ✅ 结果类型自定义
- ✅ 适合一次性复杂查询

**缺点**:
- ⚠️ 列名、表名在字符串中，失去编译时检查
- ⚠️ 重构时需要手动更新SQL

---

## 未来计划：扁平化多表JOIN API

**目标API**（未来版本可能支持）：

```scala
// 理想的API：扁平的参数和结果类型
query[User]
  .join(query[Order])
  .on((u, o) => u.id == o.userId)
  .join(query[Product])
  .on((u, o, p) => o.productId == p.id)  // 扁平的3个参数
  .execute  // List[(User, Order, Product)] - 扁平的元组
```

**实现难度**：非常高
- 需要为每个参数数量（2, 3, 4, ...）生成不同的宏
- 需要复杂的类型级编程（HList/Shapeless）
- 编译时间会显著增加

**优先级**：低（可以通过方案A和方案B解决大部分场景）

---

## 使用建议

### 何时使用 DSL JOIN（方案A）

- ✅ 2-3个表的简单JOIN
- ✅ JOIN条件简单（等值连接）
- ✅ 需要链式组合filter/map/sortBy
- ✅ 希望利用类型安全

示例：
```scala
// 好：2个表，简单条件
query[User]
  .join(query[Order])
  .on((u, o) => u.id == o.userId)
  .filter((u, o) => o.status == "completed")
  .execute

// 可以：3个表，需要扁平化
query[User]
  .join(query[Order])
  .on((u, o) => u.id == o.userId)
  .join(query[Product])
  .on((uo, p) => uo._2.productId == p.id)
  .map { case ((u, o), p) => (u.name, o.total, p.name) }
  .execute
```

### 何时使用 Raw SQL（方案B）

- ✅ 4个或更多表的复杂JOIN
- ✅ 需要子查询、CTE、窗口函数
- ✅ 需要复杂的聚合和分组
- ✅ 一次性查询，不需要动态组合

示例：
```scala
// 好：复杂的多表JOIN + 聚合
query.raw[(String, Long, BigDecimal)](
  """
  SELECT
    u.name,
    COUNT(DISTINCT o.id) as order_count,
    COALESCE(SUM(o.total), 0) as total_spent
  FROM users u
  LEFT JOIN orders o ON u.id = o.user_id
  LEFT JOIN order_items oi ON o.id = oi.order_id
  LEFT JOIN products p ON oi.product_id = p.id
  WHERE p.category = ? OR p.category IS NULL
  GROUP BY u.id, u.name
  HAVING COUNT(o.id) > ?
  ORDER BY total_spent DESC
  LIMIT 10
  """,
  List("Electronics", 5)
).execute
```

---

## 完整示例

### 示例1：用户订单商品（3表JOIN + 扁平化）

```scala
@table("USERS")
case class User(
  @pk id: Long,
  name: String,
  email: String
)

@table("ORDERS")
case class Order(
  @pk id: Long,
  userId: Long,
  productId: Long,
  total: BigDecimal,
  status: String
)

@table("PRODUCTS")
case class Product(
  @pk id: Long,
  name: String,
  price: BigDecimal
)

// 查询：用户购买的商品
def getUserPurchases(userId: Long): ZIO[DbContext, SQLException, List[(String, String, BigDecimal)]] =
  query[User]
    .filter(_.id == userId)
    .join(query[Order])
    .on((u, o) => u.id == o.userId)
    .join(query[Product])
    .on((uo, p) => uo._2.productId == p.id)
    .map { case ((u, o), p) =>
      (u.name, p.name, o.total)
    }
    .execute
```

### 示例2：复杂统计查询（使用Raw SQL）

```scala
case class UserStats(
  userName: String,
  totalOrders: Long,
  completedOrders: Long,
  totalSpent: BigDecimal,
  avgOrderValue: BigDecimal
)

def getUserStats: ZIO[DbContext, SQLException, List[UserStats]] =
  query.raw[UserStats](
    """
    SELECT
      u.name as user_name,
      COUNT(o.id) as total_orders,
      COUNT(CASE WHEN o.status = 'completed' THEN 1 END) as completed_orders,
      COALESCE(SUM(o.total), 0) as total_spent,
      COALESCE(AVG(o.total), 0) as avg_order_value
    FROM users u
    LEFT JOIN orders o ON u.id = o.user_id
    GROUP BY u.id, u.name
    HAVING COUNT(o.id) > 0
    ORDER BY total_spent DESC
    """
  ).execute
```

---

## 总结

| 场景 | 推荐方案 | 优点 | 缺点 |
|------|---------|------|------|
| 2个表JOIN | DSL | 类型安全，链式组合 | - |
| 3个表JOIN | DSL + map扁平化 | 类型安全 | 需要嵌套解构 |
| 4+个表JOIN | Raw SQL | 完全控制，清晰 | 失去类型检查 |
| 复杂聚合/子查询 | Raw SQL | 表达力强 | 需要手写SQL |

**原则**：
1. 简单的JOIN优先用DSL（类型安全）
2. 复杂的JOIN用Raw SQL（可读性）
3. 混合使用：DSL构建基础查询，Raw SQL处理复杂逻辑
