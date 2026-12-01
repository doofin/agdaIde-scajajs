package vscextension

import scala.scalajs.js

import typings.vscode.mod as vscode

import com.ecofunctor.vsc.facade.vscodeUtils.*

object AgdaCompletionProvider {
  private val triggerCharacters =
    (('a' to 'z') ++ ('A' to 'Z') ++ ".!#$%&*+-/:<=>?@\\^|~_".toSeq).distinct.map(_.toString)

  def register(context: vscode.ExtensionContext, client: AgdaClient): Unit = {
    client.logCompletionDebug("completion provider registered")
    val provider = new js.Object {
      def provideCompletionItems(
          document: vscode.TextDocument,
          position: vscode.Position,
          _token: vscode.CancellationToken,
          _context: vscode.CompletionContext
      ): js.Promise[js.Array[vscode.CompletionItem]] =
        if (!client.isDirectBackend) {
          client.logCompletionDebug(
            s"skipped request for ${document.uri.fsPath}: backend is not direct Agda"
          )
          js.Promise.resolve(js.Array[vscode.CompletionItem]())
        } else {
          val line = document.lineAt(position.line.toInt).text
          val prefix = agdaCompletionLogic.prefixAt(line, position.character.toInt)
          client.logCompletionDebug(
            s"request file=${document.uri.fsPath} version=${document.version.toInt} " +
              s"position=${position.line.toInt}:${position.character.toInt} prefix='$prefix'"
          )
          client
            .completionSymbols(context, document)
            .`then`((contents: js.Array[agdaParsing.ModuleContent]) => {
              val matches = agdaCompletionLogic.matchingSymbols(contents.toVector, prefix)
              client.logCompletionDebug(
                s"result file=${document.uri.fsPath} prefix='$prefix' " +
                  s"catalog=${contents.length} matches=${matches.length} " +
                  s"candidates=${matches.take(8).map(_.name).mkString(",")}"
              )
              js.Array(matches.map { content =>
                val item = new vscode.CompletionItem(content.name, vscode.CompletionItemKind.Text)
                item.detail = content.typeText
                item.filterText = content.name
                item
              }*)
            })
        }
    }.asInstanceOf[vscode.CompletionItemProvider[vscode.CompletionItem]]
    context.pushDisposable(
      vscode.languages.registerCompletionItemProvider("agda", provider, triggerCharacters*)
    )
  }
}
