package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*
import scala.scalajs.js.Thenable.Implicits.*
import scala.scalajs.js.timers.setTimeout

import typings.vscode.mod as vscode
import typings.std.PromiseLike.PromiseLikeOps

import inteTestUtils.*
import inteTestUtils.implicitConv.*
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

  private val selectionSource =
    """module AgdaSelectionIntegration where
      |data Nat : Set where
      |  zero : Nat
      |  suc : Nat → Nat
      |
      |zc : Nat
      |zc = zero
      |
      |nc : Nat → Nat
      |nc x = suc x
      |
      |n : Nat
      |n = zero
      |
      |nind : Nat → (Nat → Nat) → Nat → Nat
      |nind zc nc n = zc
      |
      |use : Nat
      |use = nind zc nc n
      |""".stripMargin

  def run(): Unit = {
    val extension = vscode.extensions.getExtension[js.Any](extensionId).get

    suite("Agda language features") { () =>
      test("preserves highlighting from the last successful load") { () =>
        runNavigationTest(extension).toJSPromise
      }
      test("expands function applications from each token") { () =>
        runSelectionTest(extension).toJSPromise
      }
    }
  }

  private def waitFor(millis: Int): Future[Unit] = {
    val completed = Promise[Unit]()
    setTimeout(millis)(completed.success(()))
    completed.future
  }

  private def selectionTexts(
      document: vscode.TextDocument,
      selection: vscode.SelectionRange
  ): Vector[String] =
    document.getText(selection.range) +:
      selection.parent.toOption.toVector.flatMap(parent => selectionTexts(document, parent))

  private def runSelectionTest(extension: vscode.Extension[_]): Future[Unit] = {
    val (documentF, uri) = createDocumentFixture(
      extension,
      "AgdaSelectionIntegration.agda",
      selectionSource,
      () =>
        vscode.workspace
          .getConfiguration("agdaMode")
          .update("connection.backend", "agda", vscode.ConfigurationTarget.Global)
          .toFuture
          .map(_ => ())
    )
    documentF
      .flatMap { document =>
        vscode.window.showTextDocument(document).toFuture.map(_ => document)
      }
      .flatMap { document =>
        val application = "nind zc nc n"
        val text = document.getText()
        val applicationStart = text.lastIndexOf(application)
        if (applicationStart < 0)
          Future.failed(new AssertionError("The integration fixture has no application to select."))
        else {
          val atoms = Vector("nind", "zc", "nc", "n")
          val (_, positions) = atoms.foldLeft((applicationStart, Vector.empty[vscode.Position])) {
            case ((from, accumulated), atom) =>
              val atomStart = text.indexOf(atom, from)
              if (atomStart < 0)
                throw new AssertionError(s"Could not locate '$atom' in the application fixture.")
              val cursorOffset = atomStart + atom.length / 2
              (atomStart + atom.length, accumulated :+ document.positionAt(cursorOffset))
          }

          vscode.commands
            .executeCommand[js.Array[vscode.SelectionRange]](
              "vscode.executeSelectionRangeProvider",
              document.uri,
              js.Array(positions*)
            )
            .toFuture
            .map(_.toVector)
            .flatMap { selections =>
              val everyAtomExpandsToApplication =
                selections.length == positions.length &&
                  atoms.zip(selections).forall { case (atom, selection) =>
                    document.getText(selection.range) == atom &&
                    selection.parent.toOption.exists(parent => document.getText(parent.range) == application)
                  }
              if (!everyAtomExpandsToApplication)
                Future.failed(
                  new AssertionError(
                    s"Selection provider did not expand every atom to '$application': " +
                      selections
                        .map(selection => selectionTexts(document, selection).mkString(" -> "))
                        .mkString("; ")
                  )
                )
              else Future.successful(())
            }
        }
      }
      .andThen { case _ =>
        vscode.commands.executeCommand[js.Any]("agda-mode.quit")
        deleteDocumentFixture(
          uri,
          Seq(uri.fsPath.stripSuffix(".agda") + ".agdai")
        )
      }
  }

  private def runNavigationTest(extension: vscode.Extension[_]): Future[Unit] = {
    val (documentF, uri) = createDocumentFixture(
      extension,
      "AgdaLanguageFeatures.agda",
      source,
      () =>
        vscode.workspace
          .getConfiguration("agdaMode")
          .update("connection.backend", "agda", vscode.ConfigurationTarget.Global)
          .toFuture
          .map(_ => ())
    )
    documentF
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
            ).flatMap { _ =>
              val edit = new vscode.WorkspaceEdit()
              val originalText = document.getText()
              val insertionOffset = originalText.indexOf("use : Nat")
              val insertedComment = "-- inserted before the existing reference\n"
              val endPosition = document.positionAt(originalText.length)
              edit.replace(
                document.uri,
                new vscode.Range(
                  document.positionAt(insertionOffset),
                  document.positionAt(insertionOffset)
                ),
                insertedComment
              )
              edit.replace(
                document.uri,
                new vscode.Range(endPosition, endPosition),
                "\ninvalid : Nat\ninvalid = notInScope\n"
              )
              vscode.workspace.applyEdit(edit).toFuture.flatMap { applied =>
                if (!applied)
                  Future.failed(new AssertionError("Could not make the module invalid for the reload test."))
                else {
                  val editedReferencePosition =
                    document.positionAt(referenceOffset + insertedComment.length + 1)
                  def definitionLocations(): Future[Vector[vscode.Location]] =
                    vscode.commands
                      .executeCommand[js.Array[vscode.Location]](
                        "vscode.executeDefinitionProvider",
                        document.uri,
                        editedReferencePosition
                      )
                      .toFuture
                      .map(_.toVector)
                  eventually(
                    definitionLocations(),
                    locations =>
                      locations
                        .exists(location => location.uri.fsPath == uri.fsPath && location.range.start.line.toInt == 2),
                    "highlight-backed definition while the edited module is invalid"
                  ).flatMap { _ =>
                    vscode.commands
                      .executeCommand[js.Any]("agda-mode.load")
                      .toFuture
                      .flatMap(_ => waitFor(1200))
                      .flatMap { _ =>
                        eventually(
                          definitionLocations(),
                          locations =>
                            locations.exists(location =>
                              location.uri.fsPath == uri.fsPath && location.range.start.line.toInt == 2
                            ),
                          "highlight-backed definition after a failed Load"
                        ).map(_ => ())
                      }
                  }
                }
              }
            }
          }
        }
      }
      .andThen { case _ =>
        vscode.commands.executeCommand[js.Any]("agda-mode.quit")
        deleteDocumentFixture(uri)
      }
  }
}
