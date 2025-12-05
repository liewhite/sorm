package zio.jooq.schema

import org.jooq.SQLDialect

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
  def render(dialect: SQLDialect): String
}

object SqlType {
  case object TinyInt extends SqlType {
    def render(dialect: SQLDialect): String = "TINYINT"
  }

  case object SmallInt extends SqlType {
    def render(dialect: SQLDialect): String = "SMALLINT"
  }

  case object Integer extends SqlType {
    def render(dialect: SQLDialect): String = dialect match {
      case SQLDialect.POSTGRES => "INTEGER"
      case _ => "INT"
    }
  }

  case object BigInt extends SqlType {
    def render(dialect: SQLDialect): String = "BIGINT"
  }

  case object Float extends SqlType {
    def render(dialect: SQLDialect): String = dialect match {
      case SQLDialect.POSTGRES => "REAL"
      case _ => "FLOAT"
    }
  }

  case object Double extends SqlType {
    def render(dialect: SQLDialect): String = dialect match {
      case SQLDialect.POSTGRES => "DOUBLE PRECISION"
      case _ => "DOUBLE"
    }
  }

  case object Boolean extends SqlType {
    def render(dialect: SQLDialect): String = dialect match {
      case SQLDialect.MYSQL => "TINYINT(1)"
      case _ => "BOOLEAN"
    }
  }

  case class Varchar(length: Int) extends SqlType {
    def render(dialect: SQLDialect): String = s"VARCHAR($length)"
  }

  case object Text extends SqlType {
    def render(dialect: SQLDialect): String = "TEXT"
  }

  case class Decimal(precision: Int, scale: Int) extends SqlType {
    def render(dialect: SQLDialect): String = s"DECIMAL($precision, $scale)"
  }

  case object Date extends SqlType {
    def render(dialect: SQLDialect): String = "DATE"
  }

  case object Time extends SqlType {
    def render(dialect: SQLDialect): String = "TIME"
  }

  case object Timestamp extends SqlType {
    def render(dialect: SQLDialect): String = dialect match {
      case SQLDialect.POSTGRES => "TIMESTAMP"
      case SQLDialect.MYSQL => "DATETIME"
      case _ => "TIMESTAMP"
    }
  }

  case object TimestampWithTZ extends SqlType {
    def render(dialect: SQLDialect): String = dialect match {
      case SQLDialect.POSTGRES => "TIMESTAMP WITH TIME ZONE"
      case SQLDialect.MYSQL => "DATETIME"  // MySQL doesn't support WITH TIME ZONE
      case _ => "TIMESTAMP WITH TIME ZONE"
    }
  }

  case object Uuid extends SqlType {
    def render(dialect: SQLDialect): String = dialect match {
      case SQLDialect.POSTGRES => "UUID"
      case SQLDialect.MYSQL => "CHAR(36)"
      case _ => "UUID"
    }
  }

  case object Blob extends SqlType {
    def render(dialect: SQLDialect): String = dialect match {
      case SQLDialect.POSTGRES => "BYTEA"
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
