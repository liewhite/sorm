package zio.jooq.schema

import scala.quoted.*
import org.jooq.{DSLContext, SQLDialect}
import org.jooq.impl.DSL
import zio.*
import javax.sql.DataSource
import java.sql.SQLException
import zio.jooq.annotation.*

/** Migration result */
case class MigrationResult(
  tableName: String,
  diffs: List[SchemaDiff],
  executedDDLs: List[String],
  success: Boolean,
  error: Option[String] = None
)

/** Schema Migrator - handles database schema migrations
  *
  * @deprecated Use Query.migrate[T] instead. Example: `Query.h2.migrate[User]`
  */
@deprecated("Use Query.migrate[T] instead", "0.2.0")
class Migrator(val dialect: SQLDialect) {

  /** Migrate a table based on case class definition - compile time macro entry */
  inline def migrate[T <: Product]: ZIO[DataSource, SQLException, MigrationResult] =
    ${ MigratorMacro.migrateImpl[T]('this) }

  /** Preview migration DDL without executing */
  inline def preview[T <: Product]: List[String] =
    ${ MigratorMacro.previewImpl[T]('this) }

  /** Generate CREATE TABLE DDL for a case class */
  inline def createTableDDL[T <: Product]: String =
    ${ MigratorMacro.createTableDDLImpl[T]('this) }

  /** Read current table schema from database */
  def readTableSchema(tableName: String): ZIO[DataSource, SQLException, Option[TableDef]] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          val metaData = conn.getMetaData
          val catalog = conn.getCatalog
          val schemaPattern = dialect match {
            case SQLDialect.POSTGRES => "public"
            case _ => null
          }

          // Check if table exists - try both original and uppercase
          var tableExists = false
          val tables = metaData.getTables(catalog, schemaPattern, tableName, Array("TABLE"))
          if (tables.next()) {
            tableExists = true
          }
          tables.close()

          if (!tableExists) {
            val tablesUpper = metaData.getTables(catalog, schemaPattern, tableName.toUpperCase, Array("TABLE"))
            if (tablesUpper.next()) {
              tableExists = true
            }
            tablesUpper.close()
          }

          if (!tableExists) {
            None
          } else {
            val actualTableName = tableName

            // Read columns
            val columnsRs = metaData.getColumns(catalog, schemaPattern, actualTableName, null)
            var columns = List.empty[ColumnDef]
            while (columnsRs.next()) {
              val colName = columnsRs.getString("COLUMN_NAME")
              val typeName = columnsRs.getString("TYPE_NAME")
              val nullable = columnsRs.getInt("NULLABLE") != java.sql.DatabaseMetaData.columnNoNulls
              val autoInc = columnsRs.getString("IS_AUTOINCREMENT") == "YES"
              val defaultVal = Option(columnsRs.getString("COLUMN_DEF"))

              columns = columns :+ ColumnDef(
                name = colName,
                sqlType = SqlType.parse(typeName),
                nullable = nullable,
                autoIncrement = autoInc,
                defaultValue = defaultVal
              )
            }
            columnsRs.close()

            // If no columns found, try uppercase table name
            if (columns.isEmpty) {
              val columnsRsUpper = metaData.getColumns(catalog, schemaPattern, actualTableName.toUpperCase, null)
              while (columnsRsUpper.next()) {
                val colName = columnsRsUpper.getString("COLUMN_NAME")
                val typeName = columnsRsUpper.getString("TYPE_NAME")
                val nullable = columnsRsUpper.getInt("NULLABLE") != java.sql.DatabaseMetaData.columnNoNulls
                val autoInc = columnsRsUpper.getString("IS_AUTOINCREMENT") == "YES"
                val defaultVal = Option(columnsRsUpper.getString("COLUMN_DEF"))

                columns = columns :+ ColumnDef(
                  name = colName,
                  sqlType = SqlType.parse(typeName),
                  nullable = nullable,
                  autoIncrement = autoInc,
                  defaultValue = defaultVal
                )
              }
              columnsRsUpper.close()
            }

            if (columns.isEmpty) {
              None
            } else {
              // Read primary key
              val pkRs = metaData.getPrimaryKeys(catalog, schemaPattern, actualTableName)
              var pkColumns = List.empty[(String, Int)]
              while (pkRs.next()) {
                val colName = pkRs.getString("COLUMN_NAME")
                val keySeq = pkRs.getInt("KEY_SEQ")
                pkColumns = pkColumns :+ (colName, keySeq)
              }
              pkRs.close()

              // Also try uppercase
              if (pkColumns.isEmpty) {
                val pkRsUpper = metaData.getPrimaryKeys(catalog, schemaPattern, actualTableName.toUpperCase)
                while (pkRsUpper.next()) {
                  val colName = pkRsUpper.getString("COLUMN_NAME")
                  val keySeq = pkRsUpper.getInt("KEY_SEQ")
                  pkColumns = pkColumns :+ (colName, keySeq)
                }
                pkRsUpper.close()
              }

              val primaryKey = if pkColumns.nonEmpty then
                Some(pkColumns.sortBy(_._2).map(_._1))
              else None

              // Read indexes
              val idxRs = metaData.getIndexInfo(catalog, schemaPattern, actualTableName, false, false)
              var indexMap = Map.empty[String, (Boolean, List[(String, Int)])]
              while (idxRs.next()) {
                val idxName = Option(idxRs.getString("INDEX_NAME")).getOrElse("")
                if (idxName.nonEmpty && !idxName.toUpperCase.contains("PRIMARY")) {
                  val unique = !idxRs.getBoolean("NON_UNIQUE")
                  val colName = idxRs.getString("COLUMN_NAME")
                  val ordinal = idxRs.getInt("ORDINAL_POSITION")
                  val existing = indexMap.getOrElse(idxName, (unique, List.empty))
                  indexMap = indexMap + (idxName -> (unique, existing._2 :+ (colName, ordinal)))
                }
              }
              idxRs.close()

              val indexes = indexMap.map { case (name, (unique, cols)) =>
                IndexDef(name, cols.sortBy(_._2).map(_._1), unique)
              }.toList

              Some(TableDef(actualTableName, columns, primaryKey, indexes))
            }
          }
        } finally {
          conn.close()
        }
      }.refineToOrDie[SQLException]
    }

  /** Execute DDL statements */
  def executeDDL(ddls: List[String]): ZIO[DataSource, SQLException, Unit] =
    ZIO.serviceWithZIO[DataSource] { ds =>
      ZIO.attemptBlocking {
        val conn = ds.getConnection()
        try {
          val dsl = DSL.using(conn, dialect)
          ddls.foreach { ddl =>
            dsl.execute(ddl)
          }
        } finally {
          conn.close()
        }
      }.refineToOrDie[SQLException]
    }

  /** Execute migration with a given expected schema */
  def executeMigration(expected: TableDef): ZIO[DataSource, SQLException, MigrationResult] = {
    for {
      actual <- readTableSchema(expected.name)
      diffs = SchemaDiff.compare(expected, actual)
      ddls = diffs.map(_.toSql(dialect))
      result <- if ddls.isEmpty then
        ZIO.succeed(MigrationResult(expected.name, diffs, ddls, true))
      else
        executeDDL(ddls).as(MigrationResult(expected.name, diffs, ddls, true))
          .catchAll { e =>
            ZIO.succeed(MigrationResult(expected.name, diffs, ddls, false, Some(e.getMessage)))
          }
    } yield result
  }
}

/** @deprecated Use Query instead. Example: `Query.h2.migrate[User]` */
@deprecated("Use Query instead", "0.2.0")
object Migrator {
  def apply(dialect: SQLDialect): Migrator = new Migrator(dialect)

  val postgres: Migrator = Migrator(SQLDialect.POSTGRES)
  val mysql: Migrator = Migrator(SQLDialect.MYSQL)
  val h2: Migrator = Migrator(SQLDialect.H2)
  val sqlite: Migrator = Migrator(SQLDialect.SQLITE)
}

/** Macro implementations for Migrator */
object MigratorMacro {
  import zio.jooq.`macro`.SchemaReader

  def migrateImpl[T <: Product: Type](migratorExpr: Expr[Migrator])(using Quotes): Expr[ZIO[DataSource, SQLException, MigrationResult]] = {
    import quotes.reflect.*

    val tableDef = buildTableDefExpr[T]

    '{
      val migrator = $migratorExpr
      val expected = $tableDef
      migrator.executeMigration(expected)
    }
  }

  def previewImpl[T <: Product: Type](migratorExpr: Expr[Migrator])(using Quotes): Expr[List[String]] = {
    import quotes.reflect.*

    val tableDefExpr = buildTableDefExpr[T]

    '{
      val migrator = $migratorExpr
      val expected = $tableDefExpr
      // For preview, we generate CREATE TABLE DDL directly
      List(SchemaDiff.CreateTable(expected).toSql(migrator.dialect))
    }
  }

  def createTableDDLImpl[T <: Product: Type](migratorExpr: Expr[Migrator])(using Quotes): Expr[String] = {
    import quotes.reflect.*

    val tableDefExpr = buildTableDefExpr[T]

    '{
      val migrator = $migratorExpr
      val tblDef = $tableDefExpr
      SchemaDiff.CreateTable(tblDef).toSql(migrator.dialect)
    }
  }

  private def buildTableDefExpr[T <: Product: Type](using Quotes): Expr[TableDef] = {
    import quotes.reflect.*

    val sym = TypeRepr.of[T].typeSymbol

    if !sym.flags.is(Flags.Case) then
      report.errorAndAbort(s"${sym.name} must be a case class")

    val tableName = extractTableName(sym)
    val columnDefs = extractColumnDefs[T](sym)
    val primaryKey = extractPrimaryKey[T](sym)
    val indexes = extractIndexes[T](sym)

    '{
      TableDef(
        ${ Expr(tableName) },
        ${ Expr.ofList(columnDefs) },
        ${ primaryKey },
        ${ Expr.ofList(indexes) }
      )
    }
  }

  private def extractTableName(using Quotes)(sym: quotes.reflect.Symbol): String = {
    import quotes.reflect.*

    sym.annotations.collectFirst {
      case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
        if tpt.tpe =:= TypeRepr.of[table] => name
    }.getOrElse(toSnakeCase(sym.name))
  }

  private def extractColumnDefs[T: Type](using Quotes)(sym: quotes.reflect.Symbol): List[Expr[ColumnDef]] = {
    import quotes.reflect.*

    val constructorParams = sym.primaryConstructor.paramSymss.flatten
    val caseFields = sym.caseFields

    constructorParams.zipWithIndex.map { case (param, idx) =>
      val colName = param.annotations.collectFirst {
        case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
          if tpt.tpe =:= TypeRepr.of[column] => name
      }.getOrElse(toSnakeCase(param.name))

      val isAutoInc = param.annotations.exists { ann =>
        ann.tpe =:= TypeRepr.of[autoIncrement] ||
        (ann match {
          case Apply(Select(New(tpt), _), _) => tpt.tpe =:= TypeRepr.of[autoIncrement]
          case _ => false
        })
      }

      // Get field type
      val fieldType = if idx < caseFields.length then
        caseFields(idx).tree match {
          case vd: ValDef => vd.tpt.tpe
          case _ => TypeRepr.of[Any]
        }
      else TypeRepr.of[Any]

      val (isOption, innerType) = fieldType match {
        case AppliedType(outer, List(inner)) if outer.typeSymbol == TypeRepr.of[Option[?]].typeSymbol =>
          (true, inner)
        case other =>
          (false, other)
      }

      val sqlTypeExpr = scalaTypeToSqlType(innerType)

      '{
        ColumnDef(
          ${ Expr(colName) },
          $sqlTypeExpr,
          ${ Expr(isOption) },
          ${ Expr(isAutoInc) },
          None
        )
      }
    }
  }

  private def extractPrimaryKey[T: Type](using Quotes)(sym: quotes.reflect.Symbol): Expr[Option[List[String]]] = {
    import quotes.reflect.*

    val constructorParams = sym.primaryConstructor.paramSymss.flatten

    val pkColumns = constructorParams.filter { param =>
      param.annotations.exists { ann =>
        ann.tpe =:= TypeRepr.of[pk] ||
        (ann match {
          case Apply(Select(New(tpt), _), _) => tpt.tpe =:= TypeRepr.of[pk]
          case _ => false
        })
      }
    }.map { param =>
      param.annotations.collectFirst {
        case Apply(Select(New(tpt), _), List(Literal(StringConstant(name))))
          if tpt.tpe =:= TypeRepr.of[column] => name
      }.getOrElse(toSnakeCase(param.name))
    }

    if pkColumns.isEmpty then '{ None }
    else '{ Some(${ Expr(pkColumns) }) }
  }

  private def extractIndexes[T: Type](using Quotes)(sym: quotes.reflect.Symbol): List[Expr[IndexDef]] = {
    import quotes.reflect.*

    val constructorParams = sym.primaryConstructor.paramSymss.flatten

    constructorParams.flatMap { param =>
      param.annotations.collect {
        case Apply(Select(New(tpt), _), args) if tpt.tpe =:= TypeRepr.of[index] =>
          val indexName = args.collectFirst {
            case Literal(StringConstant(name)) => name
          }.getOrElse("")

          val isUnique = args.collectFirst {
            case NamedArg("unique", Literal(BooleanConstant(v))) => v
          }.getOrElse(false)

          val colName = param.annotations.collectFirst {
            case Apply(Select(New(tpt2), _), List(Literal(StringConstant(name))))
              if tpt2.tpe =:= TypeRepr.of[column] => name
          }.getOrElse(toSnakeCase(param.name))

          val actualIndexName = if indexName.isEmpty then s"idx_${colName}" else indexName

          '{ IndexDef(${ Expr(actualIndexName) }, List(${ Expr(colName) }), ${ Expr(isUnique) }) }
      }
    }
  }

  private def scalaTypeToSqlType(using Quotes)(tpe: quotes.reflect.TypeRepr): Expr[SqlType] = {
    import quotes.reflect.*

    if tpe =:= TypeRepr.of[Int] then '{ SqlType.Integer }
    else if tpe =:= TypeRepr.of[Long] then '{ SqlType.BigInt }
    else if tpe =:= TypeRepr.of[Short] then '{ SqlType.SmallInt }
    else if tpe =:= TypeRepr.of[Byte] then '{ SqlType.TinyInt }
    else if tpe =:= TypeRepr.of[Float] then '{ SqlType.Float }
    else if tpe =:= TypeRepr.of[Double] then '{ SqlType.Double }
    else if tpe =:= TypeRepr.of[Boolean] then '{ SqlType.Boolean }
    else if tpe =:= TypeRepr.of[String] then '{ SqlType.Varchar(255) }
    else if tpe =:= TypeRepr.of[BigDecimal] then '{ SqlType.Decimal(20, 8) }
    else if tpe =:= TypeRepr.of[java.math.BigDecimal] then '{ SqlType.Decimal(20, 8) }
    else if tpe =:= TypeRepr.of[BigInt] then '{ SqlType.Decimal(38, 0) }
    else if tpe =:= TypeRepr.of[java.math.BigInteger] then '{ SqlType.Decimal(38, 0) }
    else if tpe =:= TypeRepr.of[java.time.LocalDate] then '{ SqlType.Date }
    else if tpe =:= TypeRepr.of[java.time.LocalTime] then '{ SqlType.Time }
    else if tpe =:= TypeRepr.of[java.time.LocalDateTime] then '{ SqlType.Timestamp }
    else if tpe =:= TypeRepr.of[java.time.Instant] then '{ SqlType.TimestampWithTZ }
    else if tpe =:= TypeRepr.of[java.time.OffsetDateTime] then '{ SqlType.TimestampWithTZ }
    else if tpe =:= TypeRepr.of[java.time.ZonedDateTime] then '{ SqlType.TimestampWithTZ }
    else if tpe =:= TypeRepr.of[java.util.UUID] then '{ SqlType.Uuid }
    else if tpe =:= TypeRepr.of[Array[Byte]] then '{ SqlType.Blob }
    else '{ SqlType.Varchar(255) }  // Default fallback
  }

  private def toSnakeCase(name: String): String =
    name.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase
}
