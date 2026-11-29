package vscextension.vsc

import scala.scalajs.js.annotation.JSExportTopLevel

import typings.vscode.mod as vscode

import _root_.vscextension.{AgdaClient, AgdaHighlighting}
import _root_.vscextension.AgdaLanguageFeatures

object extensionMain {

  /** The main entry for the extension, called when activated first time.
    */
  @JSExportTopLevel("activate") // Exports the function to javascript so that VSCode can load it
  def activate(context: vscode.ExtensionContext): Unit = {
    val agdaHighlighting = AgdaHighlighting()
    val agdaClient = AgdaClient(agdaHighlighting)
    agdaHighlighting.register(context)
    agdaClient.activate(context)
    AgdaLanguageFeatures.register(context, agdaClient, agdaHighlighting)
    commands.registerAllCommands(context, agdaClient)
    CodeActions.registerCodeActions(context, agdaHighlighting)
  }
}
