package zio.jooq.schema

import org.jooq.SQLDialect

/** Schema difference operations */
sealed trait SchemaDiff {
  def toSql(dialect: SQLDialect): String
}

object SchemaDiff {

  /** Create a new table */
  case class CreateTable(table: TableDef) extends SchemaDiff {
    def toSql(dialect: SQLDialect): String = {
      val columns = table.columns.map { col =>
        val nullStr = if col.nullable then "" else " NOT NULL"
        val autoIncStr = if col.autoIncrement then dialect match {
          case SQLDialect.POSTGRES => ""  // Use SERIAL type instead
          case SQLDialect.MYSQL => " AUTO_INCREMENT"
          case SQLDialect.H2 => " AUTO_INCREMENT"
          case _ => " AUTO_INCREMENT"
        } else ""
        val defaultStr = col.defaultValue.map(d => s" DEFAULT $d").getOrElse("")

        val sqlType = if col.autoIncrement && dialect == SQLDialect.POSTGRES then
          col.sqlType match {
            case SqlType.Integer => "SERIAL"
            case SqlType.BigInt => "BIGSERIAL"
            case SqlType.SmallInt => "SMALLSERIAL"
            case other => other.render(dialect)
          }
        else col.sqlType.render(dialect)

        s"  ${quoteName(col.name, dialect)} $sqlType$nullStr$autoIncStr$defaultStr"
      }

      val pkStr = table.primaryKey.map { pk =>
        s",\n  PRIMARY KEY (${pk.map(n => quoteName(n, dialect)).mkString(", ")})"
      }.getOrElse("")

      val indexStrs = table.indexes.map { idx =>
        val uniqueStr = if idx.unique then "UNIQUE " else ""
        s"CREATE ${uniqueStr}INDEX ${quoteName(idx.name, dialect)} ON ${quoteName(table.name, dialect)} (${idx.columns.map(n => quoteName(n, dialect)).mkString(", ")})"
      }

      val createTable = s"CREATE TABLE ${quoteName(table.name, dialect)} (\n${columns.mkString(",\n")}$pkStr\n)"

      if indexStrs.isEmpty then createTable
      else createTable + ";\n" + indexStrs.mkString(";\n")
    }
  }

  /** Drop a table */
  case class DropTable(tableName: String) extends SchemaDiff {
    def toSql(dialect: SQLDialect): String =
      s"DROP TABLE ${quoteName(tableName, dialect)}"
  }

  /** Add a column to existing table */
  case class AddColumn(tableName: String, column: ColumnDef) extends SchemaDiff {
    def toSql(dialect: SQLDialect): String = {
      val nullStr = if column.nullable then "" else " NOT NULL"
      val autoIncStr = if column.autoIncrement then dialect match {
        case SQLDialect.MYSQL => " AUTO_INCREMENT"
        case SQLDialect.H2 => " AUTO_INCREMENT"
        case _ => ""
      } else ""
      val defaultStr = column.defaultValue.map(d => s" DEFAULT $d").getOrElse("")

      s"ALTER TABLE ${quoteName(tableName, dialect)} ADD COLUMN ${quoteName(column.name, dialect)} ${column.sqlType.render(dialect)}$nullStr$autoIncStr$defaultStr"
    }
  }

  /** Drop a column from table */
  case class DropColumn(tableName: String, columnName: String) extends SchemaDiff {
    def toSql(dialect: SQLDialect): String =
      s"ALTER TABLE ${quoteName(tableName, dialect)} DROP COLUMN ${quoteName(columnName, dialect)}"
  }

  /** Alter a column's type or constraints */
  case class AlterColumn(tableName: String, column: ColumnDef) extends SchemaDiff {
    def toSql(dialect: SQLDialect): String = dialect match {
      case SQLDialect.POSTGRES =>
        val nullStr = if column.nullable then "DROP NOT NULL" else "SET NOT NULL"
        s"""ALTER TABLE ${quoteName(tableName, dialect)} ALTER COLUMN ${quoteName(column.name, dialect)} TYPE ${column.sqlType.render(dialect)};
           |ALTER TABLE ${quoteName(tableName, dialect)} ALTER COLUMN ${quoteName(column.name, dialect)} $nullStr""".stripMargin

      case SQLDialect.MYSQL =>
        val nullStr = if column.nullable then "NULL" else "NOT NULL"
        s"ALTER TABLE ${quoteName(tableName, dialect)} MODIFY COLUMN ${quoteName(column.name, dialect)} ${column.sqlType.render(dialect)} $nullStr"

      case _ =>
        val nullStr = if column.nullable then "" else " NOT NULL"
        s"ALTER TABLE ${quoteName(tableName, dialect)} ALTER COLUMN ${quoteName(column.name, dialect)} ${column.sqlType.render(dialect)}$nullStr"
    }
  }

  /** Add an index */
  case class AddIndex(tableName: String, index: IndexDef) extends SchemaDiff {
    def toSql(dialect: SQLDialect): String = {
      val uniqueStr = if index.unique then "UNIQUE " else ""
      s"CREATE ${uniqueStr}INDEX ${quoteName(index.name, dialect)} ON ${quoteName(tableName, dialect)} (${index.columns.map(n => quoteName(n, dialect)).mkString(", ")})"
    }
  }

  /** Drop an index */
  case class DropIndex(tableName: String, indexName: String) extends SchemaDiff {
    def toSql(dialect: SQLDialect): String = dialect match {
      case SQLDialect.MYSQL =>
        s"DROP INDEX ${quoteName(indexName, dialect)} ON ${quoteName(tableName, dialect)}"
      case _ =>
        s"DROP INDEX ${quoteName(indexName, dialect)}"
    }
  }

  /** Add primary key constraint */
  case class AddPrimaryKey(tableName: String, columns: List[String]) extends SchemaDiff {
    def toSql(dialect: SQLDialect): String =
      s"ALTER TABLE ${quoteName(tableName, dialect)} ADD PRIMARY KEY (${columns.map(n => quoteName(n, dialect)).mkString(", ")})"
  }

  /** Drop primary key constraint */
  case class DropPrimaryKey(tableName: String) extends SchemaDiff {
    def toSql(dialect: SQLDialect): String = dialect match {
      case SQLDialect.MYSQL | SQLDialect.H2 =>
        s"ALTER TABLE ${quoteName(tableName, dialect)} DROP PRIMARY KEY"
      case _ =>
        s"ALTER TABLE ${quoteName(tableName, dialect)} DROP CONSTRAINT ${tableName}_pkey"
    }
  }

  /** Quote identifier name based on dialect */
  private def quoteName(name: String, dialect: SQLDialect): String = dialect match {
    case SQLDialect.MYSQL => s"`$name`"
    case SQLDialect.POSTGRES => s""""$name""""
    case _ => s""""$name""""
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

        // Columns to drop (only if explicitly requested - commented out for safety)
        // actualTable.columns.filterNot(c => expectedColNames.contains(c.name)).foreach { col =>
        //   diffs = diffs :+ DropColumn(expected.name, col.name)
        // }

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
            // Expected has no PK, actual has PK - drop it
            diffs = diffs :+ DropPrimaryKey(expected.name)
          case (Some(expectedPk), None) =>
            // Expected has PK, actual has none - add it
            diffs = diffs :+ AddPrimaryKey(expected.name, expectedPk)
          case (Some(expectedPk), Some(actualPk)) =>
            // Both have PK, compare column lists
            if (expectedPk != actualPk) {
              // PK changed - need to drop and recreate
              diffs = diffs :+ DropPrimaryKey(expected.name)
              diffs = diffs :+ AddPrimaryKey(expected.name, expectedPk)
            }
          case (None, None) =>
            // Neither has PK, nothing to do
        }

        // Check indexes
        val actualIndexNames = actualTable.indexes.map(_.name).toSet
        val expectedIndexNames = expected.indexes.map(_.name).toSet

        // Indexes to add
        expected.indexes.filterNot(i => actualIndexNames.contains(i.name)).foreach { idx =>
          diffs = diffs :+ AddIndex(expected.name, idx)
        }

        // Indexes to drop (only if explicitly requested - commented out for safety)
        // actualTable.indexes.filterNot(i => expectedIndexNames.contains(i.name)).foreach { idx =>
        //   diffs = diffs :+ DropIndex(expected.name, idx.name)
        // }

        diffs
    }
  }
}
