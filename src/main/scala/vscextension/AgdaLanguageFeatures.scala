package vscextension

import scala.scalajs.js

import typings.vscode.mod as vscode
import com.ecofunctor.vsc.facade.vscodeUtils.*

object AgdaLanguageFeatures {
  private val operatorChars = "!#$%&*+-./:<=>?@\\^|~"

  private def isSymbolChar(char: Char): Boolean =
    Character.isLetterOrDigit(char) ||
      char == '_' ||
      char == '\'' ||
      operatorChars.contains(char)

  private def symbolAt(
      document: vscode.TextDocument,
      position: vscode.Position
  ): Option[(String, vscode.Range)] = {
    val lineNumber = position.line.toInt
    val line = document.lineAt(lineNumber).text
    val cursor = math.min(position.character.toInt, line.length)
    val index =
      if (cursor < line.length && isSymbolChar(line.charAt(cursor))) cursor
      else if (cursor > 0 && isSymbolChar(line.charAt(cursor - 1))) cursor - 1
      else -1

    if (index < 0) None
    else {
      var start = index
      var end = index + 1
      while (start > 0 && isSymbolChar(line.charAt(start - 1))) start -= 1
      while (end < line.length && isSymbolChar(line.charAt(end))) end += 1
      val range = new vscode.Range(
        new vscode.Position(lineNumber, start),
        new vscode.Position(lineNumber, end)
      )
      Some((line.substring(start, end), range))
    }
  }

  def register(
      context: vscode.ExtensionContext,
      client: AgdaClient,
      highlighting: AgdaHighlighting
  ): Unit = {
    // TODO use typings for vscode.DefinitionProvider() instead of js.Object

    val definitionProvider = new js.Object {
      def provideDefinition(
          document: vscode.TextDocument,
          position: vscode.Position,
          _token: vscode.CancellationToken
      ): js.Promise[js.Any] = {
        val target =
          if (client.isDirectBackend && document.languageId == "agda")
            highlighting.definitionAt(document, document.offsetAt(position).toInt)
          else None
        target match {
          case Some((path, agdaOffset)) =>
            new js.Promise[js.Any]((resolve, _) => {
              vscode.workspace
                .openTextDocument(vscode.Uri.file(path))
                .`then`(
                  (targetDocument: vscode.TextDocument) => {
                    val offset = agdaParsing.toUtf16Offset(targetDocument.getText(), agdaOffset - 1)
                    val location = new vscode.Location(
                      targetDocument.uri,
                      targetDocument.positionAt(offset)
                    )
                    resolve(location.asInstanceOf[js.Any])
                    ()
                  },
                  (error: Any) => {
                    js.Dynamic.global.console.error(s"Could not open Agda definition at '$path': $error")
                    resolve(null.asInstanceOf[js.Any])
                    ()
                  }
                )
            })
          case None => js.Promise.resolve(null.asInstanceOf[js.Any])
        }
      }
    }.asInstanceOf[vscode.DefinitionProvider]
    // vscode.HoverProvider()
    val hoverProvider = new js.Object {
      def provideHover(
          document: vscode.TextDocument,
          position: vscode.Position,
          _token: vscode.CancellationToken
      ): js.Promise[js.Any] =
        if (!client.isDirectBackend || document.languageId != "agda") {
          js.Promise.resolve(null.asInstanceOf[js.Any])
        } else {
          symbolAt(document, position) match {
            case None => js.Promise.resolve(null.asInstanceOf[js.Any])
            case Some((expression, range)) =>
              client
                .inferType(context, document, expression)
                .`then`((inferredType: js.UndefOr[String]) =>
                  inferredType.toOption
                    .filter(_.nonEmpty)
                    .map { result =>
                      val markdown = new vscode.MarkdownString()
                      markdown.appendCodeblock(result, "agda")
                      new vscode.Hover(markdown, range).asInstanceOf[js.Any]
                    }
                    .getOrElse(null.asInstanceOf[js.Any])
                )
          }
        }
    }.asInstanceOf[vscode.HoverProvider]

    context.pushDisposable(
      vscode.languages.registerDefinitionProvider("agda", definitionProvider)
    )
    context.pushDisposable(
      vscode.languages.registerHoverProvider("agda", hoverProvider)
    )
    AgdaSelectionRanges.register(context)
    AgdaCompletionProvider.register(context, client)
  }
}
