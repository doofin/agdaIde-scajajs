package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js
import scala.scalajs.js.Thenable
import scala.scalajs.js.JSConverters.*
import scala.scalajs.js.Thenable.Implicits.*
import scala.scalajs.js.timers.setTimeout

import typings.node.childProcessMod.spawnSync
import typings.vscode.mod as vscode
import typings.std.PromiseLike.PromiseLikeOps

import inteTestUtils.*
import inteTestUtils.implicitConv.*
import Mocha.*
import IntegrationTestMain.extensionId

/** test suite for Agda automatic hole filling and normalization
  */
object holeFillSuite {
  def agdaVersion = {
    val result = spawnSync("agda", js.Array("--numeric-version"))
    val status = result.status
    if (status != null && status.asInstanceOf[Double] == 0.0) result.stdout.toString()
    else ""
  }

  def run(): Unit = {
    val extension = vscode.extensions.getExtension[js.Any](extensionId).get

    suite("Agda extension host") { () =>
      test("activates and registers Agda commands") { () =>
        extension
          .activate()
          .`then`(_ =>
            vscode.commands
              .getCommands()
              .`then`((commands: js.Array[String]) => {
                val expected = Set(
                  "agda-mode.connect",
                  "agda-mode.load",
                  "agda-mode.compile",
                  "agda-mode.quit",
                  "agda-mode.caseSplit",
                  "agda-mode.give",
                  "agda-mode.autoSimplified"
                )
                val missing = expected.diff(commands.toSeq.toSet)
                if (missing.nonEmpty) {
                  throw new Exception(s"Agda commands were not registered: ${missing.toSeq.sorted.mkString(", ")}")
                }
              })
          )
          .asInstanceOf[Thenable[Unit]]
      }

      test("Auto (Simplified) fills the selected hole and keeps the next hole") { () =>
        runAutoFillTest(extension).toJSPromise
      }

      test("hole normalization ignores Agda comments, strings, and existing holes") { () =>
        val source = "-- ? and {}\n{- ? {- {} -} ? -}\n\"? {}\" ? {} {! keep ? and {} !}"
        val expected = "-- ? and {}\n{- ? {- {} -} ? -}\n\"? {}\" {! !} {! !} {! keep ? and {} !}"
        val actual = agdaParsing.normalizeHoleSyntax(source)
        if (actual != expected) throw new Exception(s"Unexpected normalized holes: $actual")
        Future.successful(()).toJSPromise
      }
    }
  }

  private val agdaCode1 =
    """module AgdaAutoFillIntegrationTest where
      |data Nat : Set where
      |  zero : Nat
      |  suc : Nat → Nat
      |_+_ : Nat → Nat → Nat
      |zero + n = {! !}
      |suc n + m = {! !}
      |""".stripMargin

  private def runAutoFillTest(
      extension: vscode.Extension[_]
  ): Future[Unit] = {

    val (documentF, uri) = createDocumentFixture(
      extension,
      "AgdaAutoFillIntegrationTest.agda",
      agdaCode1,
      () =>
        vscode.workspace
          .getConfiguration("agdaMode")
          .update("connection.backend", "agda", vscode.ConfigurationTarget.Global)
          .toFuture
          .map(_ => ())
    )

    documentF
      .flatMap { document =>
        vscode.window.showTextDocument(document).toFuture.map { editor =>
          val firstHole = document.getText().indexOf("zero + n = {! !}")
          if (firstHole < 0) throw new Exception("Auto integration fixture has no first goal.")
          val position = document.positionAt(firstHole + "zero + n = {! ".length)
          editor.selection = new vscode.Selection(position, position)
          (document, position)
        }
      }
      .flatMap { case (document, position) =>
        eventually(
          codeActionsAt(document, position),
          actions => actions.exists(_.command.get.command == "agda-mode.autoSimplified"),
          "Auto (Simplified) code action after loading on open"
        ).flatMap { _ =>
          vscode.commands.executeCommand[js.Any]("agda-mode.autoSimplified").toFuture
        }.flatMap(_ =>
          eventually(
            Future.successful(document.getText().replace("\r\n", "\n")),
            text => text.contains("zero + n = n") && text.contains("suc n + m = {! !}"),
            "Auto fill only the selected goal"
          )
        ).map(_ => ())
      }
      .andThen { case _ =>
        vscode.commands.executeCommand[js.Any]("agda-mode.quit")
        deleteDocumentFixture(uri)
      }
  }

}
