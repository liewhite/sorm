package sorm.schema

import sorm.ast.DataType

/** Column definition for schema operations */
case class ColumnDef(
  name: String,
  dataType: DataType,
  nullable: Boolean,
  autoIncrement: Boolean = false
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

/** Migration result */
case class MigrationResult(
  tableName: String,
  diffs: List[SchemaDiff],
  executedDDLs: List[String],
  success: Boolean,
  errorMessage: Option[String] = None
)
