package sorm.schema

import sorm.dialect.Dialect

/** Schema difference operations */
sealed trait SchemaDiff {
  def toSql(dialect: Dialect): String
}

object SchemaDiff {

  /** Create a new table */
  case class CreateTable(table: TableDef) extends SchemaDiff {
    def toSql(dialect: Dialect): String = {
      val columns = table.columns.map { col =>
        val nullStr = if col.nullable then "" else " NOT NULL"
        val autoIncStr = if col.autoIncrement then dialect.name match {
          case "PostgreSQL" => ""  // Use SERIAL type instead
          case _ => " AUTO_INCREMENT"
        } else ""
        val defaultStr = col.defaultValue.map(d => s" DEFAULT $d").getOrElse("")

        val sqlType = if col.autoIncrement && dialect.name == "PostgreSQL" then
          col.sqlType match {
            case SqlType.Integer => "SERIAL"
            case SqlType.BigInt => "BIGSERIAL"
            case SqlType.SmallInt => "SMALLSERIAL"
            case other => other.render(dialect)
          }
        else col.sqlType.render(dialect)

        s"  ${dialect.quoteIdentifier(col.name)} $sqlType$nullStr$autoIncStr$defaultStr"
      }

      val pkStr = table.primaryKey.map { pk =>
        s",\n  PRIMARY KEY (${pk.map(n => dialect.quoteIdentifier(n)).mkString(", ")})"
      }.getOrElse("")

      val indexStrs = table.indexes.map { idx =>
        val uniqueStr = if idx.unique then "UNIQUE " else ""
        s"CREATE ${uniqueStr}INDEX ${dialect.quoteIdentifier(idx.name)} ON ${dialect.quoteIdentifier(table.name)} (${idx.columns.map(n => dialect.quoteIdentifier(n)).mkString(", ")})"
      }

      val createTable = s"CREATE TABLE ${dialect.quoteIdentifier(table.name)} (\n${columns.mkString(",\n")}$pkStr\n)"

      if indexStrs.isEmpty then createTable
      else createTable + ";\n" + indexStrs.mkString(";\n")
    }
  }

  /** Drop a table */
  case class DropTable(tableName: String) extends SchemaDiff {
    def toSql(dialect: Dialect): String =
      s"DROP TABLE ${dialect.quoteIdentifier(tableName)}"
  }

  /** Add a column to existing table */
  case class AddColumn(tableName: String, column: ColumnDef) extends SchemaDiff {
    def toSql(dialect: Dialect): String = {
      val nullStr = if column.nullable then "" else " NOT NULL"
      val autoIncStr = if column.autoIncrement then dialect.name match {
        case "MySQL" | "H2" => " AUTO_INCREMENT"
        case _ => ""
      } else ""
      val defaultStr = column.defaultValue.map(d => s" DEFAULT $d").getOrElse("")

      s"ALTER TABLE ${dialect.quoteIdentifier(tableName)} ADD COLUMN ${dialect.quoteIdentifier(column.name)} ${column.sqlType.render(dialect)}$nullStr$autoIncStr$defaultStr"
    }
  }

  /** Drop a column from table */
  case class DropColumn(tableName: String, columnName: String) extends SchemaDiff {
    def toSql(dialect: Dialect): String =
      s"ALTER TABLE ${dialect.quoteIdentifier(tableName)} DROP COLUMN ${dialect.quoteIdentifier(columnName)}"
  }

  /** Alter a column's type or constraints */
  case class AlterColumn(tableName: String, column: ColumnDef) extends SchemaDiff {
    def toSql(dialect: Dialect): String = dialect.name match {
      case "PostgreSQL" =>
        val nullStr = if column.nullable then "DROP NOT NULL" else "SET NOT NULL"
        s"""ALTER TABLE ${dialect.quoteIdentifier(tableName)} ALTER COLUMN ${dialect.quoteIdentifier(column.name)} TYPE ${column.sqlType.render(dialect)};
           |ALTER TABLE ${dialect.quoteIdentifier(tableName)} ALTER COLUMN ${dialect.quoteIdentifier(column.name)} $nullStr""".stripMargin

      case "MySQL" =>
        val nullStr = if column.nullable then "NULL" else "NOT NULL"
        s"ALTER TABLE ${dialect.quoteIdentifier(tableName)} MODIFY COLUMN ${dialect.quoteIdentifier(column.name)} ${column.sqlType.render(dialect)} $nullStr"

      case _ =>
        val nullStr = if column.nullable then "" else " NOT NULL"
        s"ALTER TABLE ${dialect.quoteIdentifier(tableName)} ALTER COLUMN ${dialect.quoteIdentifier(column.name)} ${column.sqlType.render(dialect)}$nullStr"
    }
  }

  /** Add an index */
  case class AddIndex(tableName: String, index: IndexDef) extends SchemaDiff {
    def toSql(dialect: Dialect): String = {
      val uniqueStr = if index.unique then "UNIQUE " else ""
      s"CREATE ${uniqueStr}INDEX ${dialect.quoteIdentifier(index.name)} ON ${dialect.quoteIdentifier(tableName)} (${index.columns.map(n => dialect.quoteIdentifier(n)).mkString(", ")})"
    }
  }

  /** Drop an index */
  case class DropIndex(tableName: String, indexName: String) extends SchemaDiff {
    def toSql(dialect: Dialect): String = dialect.name match {
      case "MySQL" =>
        s"DROP INDEX ${dialect.quoteIdentifier(indexName)} ON ${dialect.quoteIdentifier(tableName)}"
      case _ =>
        s"DROP INDEX ${dialect.quoteIdentifier(indexName)}"
    }
  }

  /** Add primary key constraint */
  case class AddPrimaryKey(tableName: String, columns: List[String]) extends SchemaDiff {
    def toSql(dialect: Dialect): String =
      s"ALTER TABLE ${dialect.quoteIdentifier(tableName)} ADD PRIMARY KEY (${columns.map(n => dialect.quoteIdentifier(n)).mkString(", ")})"
  }

  /** Drop primary key constraint */
  case class DropPrimaryKey(tableName: String) extends SchemaDiff {
    def toSql(dialect: Dialect): String = dialect.name match {
      case "MySQL" | "H2" =>
        s"ALTER TABLE ${dialect.quoteIdentifier(tableName)} DROP PRIMARY KEY"
      case _ =>
        s"ALTER TABLE ${dialect.quoteIdentifier(tableName)} DROP CONSTRAINT ${tableName}_pkey"
    }
  }

  /** Calculate differences between expected and actual schema */
  def compare(expected: TableDef, actual: Option[TableDef]): List[SchemaDiff] = {
    actual match {
      case None =>
        // Table doesn't exist, create it
        List(CreateTable(expected))

      case Some(actualTable) =>
        var diffs = List.empty[SchemaDiff]

        // Check for new columns
        val actualColNames = actualTable.columnNames.toSet
        val expectedColNames = expected.columnNames.toSet

        // Columns to add
        expected.columns.filterNot(c => actualColNames.contains(c.name)).foreach { col =>
          diffs = diffs :+ AddColumn(expected.name, col)
        }

        // Columns to alter (type, nullability, or auto-increment changed)
        expected.columns.filter(c => actualColNames.contains(c.name)).foreach { expectedCol =>
          actualTable.column(expectedCol.name).foreach { actualCol =>
            if (expectedCol.sqlType != actualCol.sqlType ||
                expectedCol.nullable != actualCol.nullable ||
                expectedCol.autoIncrement != actualCol.autoIncrement ||
                expectedCol.defaultValue != actualCol.defaultValue) {
              diffs = diffs :+ AlterColumn(expected.name, expectedCol)
            }
          }
        }

        // Check primary key
        (expected.primaryKey, actualTable.primaryKey) match {
          case (None, Some(_)) =>
            diffs = diffs :+ DropPrimaryKey(expected.name)
          case (Some(expectedPk), None) =>
            diffs = diffs :+ AddPrimaryKey(expected.name, expectedPk)
          case (Some(expectedPk), Some(actualPk)) =>
            if (expectedPk != actualPk) {
              diffs = diffs :+ DropPrimaryKey(expected.name)
              diffs = diffs :+ AddPrimaryKey(expected.name, expectedPk)
            }
          case (None, None) =>
        }

        // Check indexes
        val actualIndexNames = actualTable.indexes.map(_.name).toSet
        val expectedIndexNames = expected.indexes.map(_.name).toSet

        // Indexes to add
        expected.indexes.filterNot(i => actualIndexNames.contains(i.name)).foreach { idx =>
          diffs = diffs :+ AddIndex(expected.name, idx)
        }

        diffs
    }
  }
}
