val scala3Version = "3.7.4"

lazy val root = project
  .in(file("."))
  .settings(
    name := "sorm",
    version := "0.1.0-SNAPSHOT",
    scalaVersion := scala3Version,

    // ZIO dependencies
    libraryDependencies ++= Seq(
      "dev.zio" %% "zio" % "2.1.14",
      "dev.zio" %% "zio-streams" % "2.1.14"
    ),

    // HikariCP connection pool
    libraryDependencies ++= Seq(
      "com.zaxxer" % "HikariCP" % "5.1.0"
    ),

    // Database drivers
    libraryDependencies ++= Seq(
      "com.mysql" % "mysql-connector-j" % "8.2.0",
      "com.h2database" % "h2" % "2.3.232"
    ),

    // Test dependencies
    libraryDependencies ++= Seq(
      "org.scalameta" %% "munit" % "1.0.0" % Test,
      "dev.zio" %% "zio-test" % "2.1.14" % Test,
      "dev.zio" %% "zio-test-sbt" % "2.1.14" % Test
    ),

    testFrameworks += new TestFramework("zio.test.sbt.ZTestFramework"),

    // Enable macro paradise for Scala 3
    scalacOptions ++= Seq(
      "-Xcheck-macros",
      "-explain"
    )
  )
