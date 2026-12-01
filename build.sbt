import scala.sys.process.*
import org.scalajs.linker.interface.{ModuleKind, ModuleInitializer, ModuleSplitStyle}

val outdir = "out" // output directory for the extension
val scala3Version = "3.3.9"
val munitVersion = "1.0.4"
val sbtOpenUseVscodeTest = false // flag to control whether `sbt open` uses vscode-test for launching VS Code
lazy val prepareExtension = taskKey[Unit]("prepare extension output")
lazy val launchVSCode = taskKey[Unit]("open VS Code extension development host")

// Scala.js unit tests run under Node without loading the VS Code extension.
lazy val pureUnitTests = project
  .in(file("src/test"))
  .enablePlugins(ScalaJSPlugin)
  .settings(
    moduleName := "pureUnitTests",
    scalaVersion := scala3Version,
    Compile / unmanagedSourceDirectories +=
      baseDirectory.value.getParentFile / "main" / "scala-pure",
    Test / unmanagedSourceDirectories := Seq(
      baseDirectory.value / "scala",
      baseDirectory.value / "java"
    ),
    Test / resourceDirectory := baseDirectory.value / "resources",
    libraryDependencies += "org.scalameta" %%% "munit" % munitVersion % Test
  )

lazy val root = project
  .in(file("."))
  .enablePlugins(
    ScalaJSPlugin,
    ScalaJSBundlerPlugin,
    ScalablyTypedConverterPlugin
  )
  .settings(
    moduleName := "vscextension",
    organization := "com.doofin",
    scalaVersion := scala3Version,
    // warn unused imports and vars
    scalacOptions ++= Seq(
      "-Wunused:all"
    ),
    libraryDependencies ++= Seq(
      "com.ecofunctor" %%% "vsc" % "0.1.0-SNAPSHOT" // only one main at a time
    ),
    Compile / unmanagedSourceDirectories +=
      baseDirectory.value / "src" / "main" / "scala-pure",
    Compile / fastOptJS / artifactPath := baseDirectory.value / "out" / "extension.js",
    Compile / fullOptJS / artifactPath := baseDirectory.value / "out" / "extension.js",
    Test / unmanagedSourceDirectories := Seq.empty,
    Test / test := (pureUnitTests / Test / test).value,
    Compile / npmDependencies ++=
      Seq(
        "@types/vscode" -> "1.96.0", //
        "@types/node" -> "16.11.7", // ts 3.7
        "@types/node-fetch" -> "2.5.12", // ts 3.7,compile error for scalablytyped
        "@vscode/prompt-tsx" -> "0.3.0-alpha.18",
        "vscode-languageclient" -> "9.0.1" // working with manuallly created facade
      ),
    stIgnore ++= List(
    ),
    prepareExtension := prepareExtensionTask().value,
    launchVSCode := {
      val base = (ThisProject / baseDirectory).value
      val log = (ThisProject / streams).value.log
      val command =
        if (sbtOpenUseVscodeTest)
          Seq("node", "scripts/open-vscode-test.mjs")
        else
          Seq(
            "code",
            s"--extensionDevelopmentPath=${base.getCanonicalPath}",
            "--verbose",
            "--wait"
          )
      val exitCode = Process(command, base).!(log)
      if (exitCode != 0) sys.error(s"Command failed ($exitCode): ${command.mkString(" ")}")
    }
  )

lazy val integrationTest = project
  .in(file("src/integrationTest"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(root)
  .settings(
    moduleName := "agda-extension-integration-test",
    scalaVersion := scala3Version,
    libraryDependencies ++= Seq(
      "org.scalameta" %%% "munit" % munitVersion
    ),
    Compile / scalaSource := baseDirectory.value / "main" / "scala",
    Compile / mainClass := Some("vscextension.IntegrationTestMain"),
    scalaJSUseMainModuleInitializer := true,
    scalaJSLinkerConfig ~= (_.withModuleKind(ModuleKind.CommonJSModule)),
    Compile / fastOptJS / artifactPath :=
      (root / baseDirectory).value / outdir / "test" / "extension.test.js"
  )

addCommandAlias("compile", ";fastOptJS")
addCommandAlias("dev", "~fastOptJS")
addCommandAlias(
  "open",
  ";fastOptJS;prepareExtension;launchVSCode"
)
addCommandAlias("fix", ";scalafixEnable;scalafixAll;")

def mLog(message: String): Unit = println(s"\u001b[33m[log] ${message}\u001b[0m")

def prepareExtensionTask(): Def.Initialize[Task[Unit]] =
  Def.task[Unit] {
    val base = (ThisProject / baseDirectory).value
    val log = (ThisProject / streams).value.log
    val output = base / outdir

    IO.createDirectory(output / "server")
    IO.createDirectory(output / "test")
    IO.copyFile(base / "package.json", output / "package.json")
    IO.copyDirectory(base / "src" / "res", output / "src" / "res")
    IO.copyFile(base / "server" / "server.js", output / "server" / "server.js")
    mLog(s"Copied server.js to output directory: ${output.getAbsolutePath}")

    def run(command: Seq[String]): Unit = {
      val exitCode = Process(command, base).!(log)
      if (exitCode != 0) sys.error(s"Command failed ($exitCode): ${command.mkString(" ")}")
    }

    run(Seq("npm", "pkg", "set", "main=./extension", "--prefix", output.getAbsolutePath))
    run(
      Seq(
        "npm",
        "install",
        "--prefix",
        output.getAbsolutePath,
        "--no-audit",
        "--no-fund"
      )
    )
  }
