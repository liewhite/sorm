package sorm.schema

import sorm.ast.DataType

/** Column definition for schema operations
  *
  * defaultValue 存储的是已渲染的 SQL 字符串（如 "CURRENT_TIMESTAMP", "'hello'"）。
  * - Expected schema (从宏生成): 宏在生成时用 dialect 渲染 DefaultValue 为字符串
  * - Actual schema (从数据库读取): 直接使用数据库返回的字符串
  * 比较时直接比较字符串即可。
  */
case class ColumnDef(
  name: String,
  dataType: DataType,
  nullable: Boolean,
  autoIncrement: Boolean = false,
  defaultValue: Option[String] = None
)

/** Index definition */
case class IndexDef(
  name: String,
  columns: List[String],
  unique: Boolean
)

/** Table definition for schema operations */
case class TableDef(
  name: String,
  columns: List[ColumnDef],
  primaryKey: Option[List[String]],
  indexes: List[IndexDef] = List.empty
) {
  def column(name: String): Option[ColumnDef] = columns.find(_.name == name)
  def columnNames: List[String] = columns.map(_.name)
}
