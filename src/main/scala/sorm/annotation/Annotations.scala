package sorm.annotation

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

// ========== 类型精确控制注解 ==========

/** 指定 VARCHAR 长度，覆盖默认的 255 */
case class varchar(length: Int) extends StaticAnnotation

/** 标记为 TEXT 类型（替代 VARCHAR） */
case class text() extends StaticAnnotation

/** 指定 DECIMAL 精度，覆盖默认的 (20, 8) */
case class decimal(precision: Int, scale: Int) extends StaticAnnotation
