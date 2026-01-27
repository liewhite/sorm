val scala3Version = "3.7.4"

lazy val root = project
  .in(file("."))
  .settings(
    name := "sorm",
    version := "0.1.0-SNAPSHOT",
    scalaVersion := scala3Version,

    // Agroal connection pool
    libraryDependencies ++= Seq(
      "io.agroal" % "agroal-pool" % "2.5"
    ),

    // Database drivers
    libraryDependencies ++= Seq(
      "com.mysql" % "mysql-connector-j" % "8.2.0",
      "com.h2database" % "h2" % "2.3.232"
    ),

    // Test dependencies
    libraryDependencies ++= Seq(
      "org.scalameta" %% "munit" % "1.0.0" % Test
    ),

    // Enable macro paradise for Scala 3
    scalacOptions ++= Seq(
      "-Xcheck-macros",
      "-explain"
    )
  )
