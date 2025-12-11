package sorm.schema

import sorm.ast.{DataType, DefaultValue}

/** Column definition for schema operations */
case class ColumnDef(
  name: String,
  dataType: DataType,
  nullable: Boolean,
  autoIncrement: Boolean = false,
  defaultValue: Option[DefaultValue] = None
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
