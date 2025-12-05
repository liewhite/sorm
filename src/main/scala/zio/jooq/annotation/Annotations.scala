package zio.jooq.annotation

import scala.annotation.StaticAnnotation

/** Table name mapping annotation */
case class table(name: String) extends StaticAnnotation

/** Column name mapping annotation */
case class column(name: String) extends StaticAnnotation

/** Primary key marker annotation (for schema migration) */
case class pk() extends StaticAnnotation

/** Index definition annotation (for schema migration) */
case class index(name: String = "", unique: Boolean = false) extends StaticAnnotation

/** Auto increment marker annotation */
case class autoIncrement() extends StaticAnnotation
