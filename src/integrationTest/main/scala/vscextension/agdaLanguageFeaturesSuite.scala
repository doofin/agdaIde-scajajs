package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*
import scala.scalajs.js.Thenable.Implicits.*

import typings.node.nodeColonfsMod
import typings.vscode.mod as vscode
import typings.std.PromiseLike.PromiseLikeOps

import testUtils.*
import testUtils.implicitConv.*
import Mocha.*
import IntegrationTestMain.extensionId

object agdaLanguageFeaturesSuite {
  private val source =
    """module AgdaLanguageFeatures where
      |data Nat : Set where
      |  zero : Nat
      |  suc : Nat → Nat
      |
      |use : Nat
      |use = zero
      |""".stripMargin

  def run(): Unit = {
    val extension = vscode.extensions.getExtension[js.Any](extensionId).get

    suite("Agda language features") { () =>
      test("provides definition and inferred type for a symbol") { () =>
        runNavigationTest(extension).toJSPromise
      }
    }
  }

  private def runNavigationTest(extension: vscode.Extension[_]): Future[Unit] = {
    val workspace = vscode.workspace.workspaceFolders.toOption
      .flatMap(_.headOption)
      .getOrElse(throw new Exception("The integration test requires an open workspace."))
    val uri = vscode.Uri.joinPath(workspace.uri, "AgdaLanguageFeatures.agda")
    val config = vscode.workspace.getConfiguration("agdaMode")
    nodeColonfsMod.writeFileSync(uri.fsPath, source)

    config
      .update("connection.backend", "agda", vscode.ConfigurationTarget.Global)
      .toFuture
      .flatMap(_ => extension.activate())
      .flatMap(_ => vscode.workspace.openTextDocument(uri))
      .flatMap { document =>
        vscode.window.showTextDocument(document).toFuture.map(_ => document)
      }
      .flatMap { document =>
        val referenceOffset = document.getText().lastIndexOf("zero")
        val referencePosition = document.positionAt(referenceOffset + 1)
        eventually(
          vscode.commands
            .executeCommand[js.Array[vscode.Location]](
              "vscode.executeDefinitionProvider",
              document.uri,
              referencePosition
            )
            .toFuture
            .map(_.toVector),
          locations => locations.exists(_.uri.fsPath == uri.fsPath),
          "Agda definition location"
        ).flatMap { locations =>
          val target = locations.find(_.uri.fsPath == uri.fsPath).get
          if (target.range.start.line.toInt != 2)
            Future.failed(new AssertionError(s"Expected the definition on line 3, found $target"))
          else {
            val hoverOffset = document.getText().lastIndexOf("zero")
            val hoverPosition = document.positionAt(hoverOffset + 1)
            eventually(
              vscode.commands
                .executeCommand[js.Array[vscode.Hover]](
                  "vscode.executeHoverProvider",
                  document.uri,
                  hoverPosition
                )
                .toFuture
                .map(_.toVector),
              hovers =>
                hovers.exists { hover =>
                  hover.contents.exists { content =>
                    val text = content.asInstanceOf[js.Dynamic]
                    val value =
                      if (js.typeOf(content.asInstanceOf[js.Any]) == "string")
                        content.asInstanceOf[String]
                      else text.selectDynamic("value").asInstanceOf[String]
                    value.contains("Nat")
                  }
                },
              "inferred type hover"
            ).map(_ => ())
          }
        }
      }
      .andThen { case _ =>
        vscode.commands.executeCommand[js.Any]("agda-mode.quit")
        nodeColonfsMod.unlinkSync(uri.fsPath)
      }
  }
}
