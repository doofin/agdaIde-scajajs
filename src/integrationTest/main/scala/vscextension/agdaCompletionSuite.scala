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

object agdaCompletionSuite {
  private val source =
    """module AgdaCompletionIntegration where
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

  private val expectedNindType = "Nat → (Nat → Nat) → Nat → Nat"

  def run(): Unit = {
    val extension = vscode.extensions.getExtension[js.Any](extensionId).get

    suite("Agda completion") { () =>
      test("uses the last successful load while editing a broken module") { () =>
        runCompletionTest(extension).toJSPromise
      }
    }
  }

  private def waitFor(millis: Int): Future[Unit] = {
    val completed = Promise[Unit]()
    setTimeout(millis)(completed.success(()))
    completed.future
  }

  private def readCompletions(
      document: vscode.TextDocument,
      position: vscode.Position
  ): Future[Vector[js.Dynamic]] =
    vscode.commands
      .executeCommand[js.Dynamic](
        "vscode.executeCompletionItemProvider",
        document.uri,
        position
      )
      .toFuture
      .map { result =>
        result
          .selectDynamic("items")
          .asInstanceOf[js.Array[js.Dynamic]]
          .toVector
      }

  private def hasTypedNind(items: Vector[js.Dynamic]): Boolean =
    items.exists { item =>
      val detail = item.selectDynamic("detail")
      item.selectDynamic("label").asInstanceOf[String] == "nind" &&
      js.typeOf(detail.asInstanceOf[js.Any]) == "string" &&
      detail.asInstanceOf[String].contains(expectedNindType)
    }

  private def replaceWithPrefixAndAssert(
      document: vscode.TextDocument,
      start: Int,
      originalLength: Int,
      prefix: String,
      expectedLabel: String,
      description: String,
      expectedDetail: Option[String] = None,
      excludedLabel: Option[String] = None
  ): Future[Unit] = {
    val edit = new vscode.WorkspaceEdit()
    edit.replace(
      document.uri,
      new vscode.Range(document.positionAt(start), document.positionAt(start + originalLength)),
      prefix
    )
    vscode.workspace.applyEdit(edit).toFuture.flatMap { applied =>
      if (!applied) Future.failed(new AssertionError(s"Could not type prefix '$prefix'."))
      else {
        val position = document.positionAt(start + prefix.length)
        eventually(
          readCompletions(document, position),
          items =>
            items.exists { item =>
              val detail = item.selectDynamic("detail")
              item.selectDynamic("label").asInstanceOf[String] == expectedLabel &&
              expectedDetail.forall { expected =>
                js.typeOf(detail.asInstanceOf[js.Any]) == "string" &&
                detail.asInstanceOf[String].contains(expected)
              }
            } &&
              !items.exists(item => excludedLabel.contains(item.selectDynamic("label").asInstanceOf[String])),
          description
        ).map(_ => ())
      }
    }
  }

  private def runCompletionTest(extension: vscode.Extension[_]): Future[Unit] = {
    val (documentF, uri) = createDocumentFixture(
      extension,
      "AgdaCompletionIntegration.agda",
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
        val sourceText = document.getText()
        val bodySymbolStart = sourceText.lastIndexOf("nind")
        val fullNamePosition = document.positionAt(bodySymbolStart + 2)

        eventually(
          readCompletions(document, fullNamePosition),
          hasTypedNind,
          "Agda completion catalog after opening the module"
        ).flatMap { _ =>
          replaceWithPrefixAndAssert(
            document,
            bodySymbolStart,
            "nind".length,
            "ni",
            "nind",
            "completion inside an expression body",
            expectedDetail = Some(expectedNindType),
            excludedLabel = Some("zero")
          )
        }.flatMap { _ =>
          vscode.commands
            .executeCommand[js.Any]("agda-mode.load")
            .toFuture
            .flatMap(_ => waitFor(1200))
            .flatMap { _ =>
              eventually(
                readCompletions(document, document.positionAt(bodySymbolStart + 2)),
                hasTypedNind,
                "completion symbols from the last successful load after a failed Load"
              ).map(_ => ())
            }
        }.flatMap { _ =>
          val currentText = document.getText()
          val signatureStart = currentText.indexOf("nind : Nat") + "nind : ".length
          replaceWithPrefixAndAssert(
            document,
            signatureStart,
            "Nat".length,
            "Na",
            "Nat",
            "completion inside a type signature",
            excludedLabel = Some("zero")
          )
        }.flatMap { _ =>
          val currentText = document.getText()
          val clauseStart = currentText.indexOf("nind zc nc n =")
          val firstArgumentStart = clauseStart + "nind ".length
          replaceWithPrefixAndAssert(
            document,
            firstArgumentStart,
            "zc".length,
            "z",
            "zc",
            "completion inside a function clause"
          )
        }
      }
      .andThen { case _ =>
        vscode.commands.executeCommand[js.Any]("agda-mode.quit")
        deleteDocumentFixture(uri, Seq(uri.fsPath.stripSuffix(".agda") + ".agdai"))
      }
  }
}
