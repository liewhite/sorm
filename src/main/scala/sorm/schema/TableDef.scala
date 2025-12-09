package sorm.schema

import sorm.dialect.Dialect

/** Column definition for schema operations */
case class ColumnDef(
  name: String,
  sqlType: SqlType,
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

/** SQL type abstraction for cross-dialect support */
sealed trait SqlType {
  def render(dialect: Dialect): String
}

object SqlType {
  case object TinyInt extends SqlType {
    def render(dialect: Dialect): String = "TINYINT"
  }

  case object SmallInt extends SqlType {
    def render(dialect: Dialect): String = "SMALLINT"
  }

  case object Integer extends SqlType {
    def render(dialect: Dialect): String = dialect.name match {
      case "PostgreSQL" => "INTEGER"
      case _ => "INT"
    }
  }

  case object BigInt extends SqlType {
    def render(dialect: Dialect): String = "BIGINT"
  }

  case object Float extends SqlType {
    def render(dialect: Dialect): String = dialect.name match {
      case "PostgreSQL" => "REAL"
      case _ => "FLOAT"
    }
  }

  case object Double extends SqlType {
    def render(dialect: Dialect): String = dialect.name match {
      case "PostgreSQL" => "DOUBLE PRECISION"
      case _ => "DOUBLE"
    }
  }

  case object Boolean extends SqlType {
    def render(dialect: Dialect): String = dialect.name match {
      case "MySQL" => "TINYINT(1)"
      case _ => "BOOLEAN"
    }
  }

  case class Varchar(length: Int) extends SqlType {
    def render(dialect: Dialect): String = s"VARCHAR($length)"
  }

  case object Text extends SqlType {
    def render(dialect: Dialect): String = "TEXT"
  }

  case class Decimal(precision: Int, scale: Int) extends SqlType {
    def render(dialect: Dialect): String = s"DECIMAL($precision, $scale)"
  }

  case object Date extends SqlType {
    def render(dialect: Dialect): String = "DATE"
  }

  case object Time extends SqlType {
    def render(dialect: Dialect): String = "TIME"
  }

  case object Timestamp extends SqlType {
    def render(dialect: Dialect): String = dialect.name match {
      case "MySQL" => "DATETIME"
      case _ => "TIMESTAMP"
    }
  }

  case object TimestampWithTZ extends SqlType {
    def render(dialect: Dialect): String = dialect.name match {
      case "MySQL" => "DATETIME"  // MySQL doesn't support WITH TIME ZONE
      case _ => "TIMESTAMP WITH TIME ZONE"
    }
  }

  case object Uuid extends SqlType {
    def render(dialect: Dialect): String = dialect.name match {
      case "MySQL" => "CHAR(36)"
      case _ => "UUID"
    }
  }

  case object Blob extends SqlType {
    def render(dialect: Dialect): String = dialect.name match {
      case "PostgreSQL" => "BYTEA"
      case _ => "BLOB"
    }
  }

  /** Parse SQL type string to SqlType (for reading from database) */
  def parse(sqlTypeStr: String): SqlType = {
    val normalized = sqlTypeStr.toUpperCase.trim
    normalized match {
      case "TINYINT" | "INT1" => TinyInt
      case "SMALLINT" | "INT2" => SmallInt
      case "INT" | "INTEGER" | "INT4" => Integer
      case "BIGINT" | "INT8" => BigInt
      case "FLOAT" | "REAL" | "FLOAT4" => Float
      case "DOUBLE" | "DOUBLE PRECISION" | "FLOAT8" => Double
      case "BOOLEAN" | "BOOL" | "BIT" => Boolean
      case s if s.startsWith("VARCHAR") || s.startsWith("CHARACTER VARYING") =>
        val len = extractLength(s).getOrElse(255)
        Varchar(len)
      case "TEXT" | "CLOB" => Text
      case s if s.startsWith("DECIMAL") || s.startsWith("NUMERIC") =>
        val (p, s2) = extractPrecisionScale(s).getOrElse((10, 2))
        Decimal(p, s2)
      case "DATE" => Date
      case "TIME" => Time
      case s if s.contains("TIMESTAMP") && s.contains("WITH TIME ZONE") => TimestampWithTZ
      case s if s.contains("TIMESTAMP") || s == "DATETIME" => Timestamp
      case "UUID" | "CHAR(36)" => Uuid
      case "BLOB" | "BYTEA" | "BINARY" => Blob
      case _ => Varchar(255)  // Default fallback
    }
  }

  private def extractLength(s: String): Option[Int] = {
    val regex = """.*\((\d+)\).*""".r
    s match {
      case regex(len) => Some(len.toInt)
      case _ => None
    }
  }

  private def extractPrecisionScale(s: String): Option[(Int, Int)] = {
    val regex = """.*\((\d+)\s*,\s*(\d+)\).*""".r
    val regex2 = """.*\((\d+)\).*""".r
    s match {
      case regex(p, sc) => Some((p.toInt, sc.toInt))
      case regex2(p) => Some((p.toInt, 0))
      case _ => None
    }
  }
}
