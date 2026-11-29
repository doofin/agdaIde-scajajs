package vscextension

import typings.vscode.mod as vscode

import com.ecofunctor.vsc.facade.vscodeUtils.*

object AgdaSelectionRanges {
  private def selectionRange(
      document: vscode.TextDocument,
      ranges: Vector[agdaSelectionRangeLogic.OffsetRange]
  ): vscode.SelectionRange = {
    def build(index: Int): vscode.SelectionRange = {
      val span = ranges(index)
      val range = new vscode.Range(document.positionAt(span.start), document.positionAt(span.end))
      if (index + 1 == ranges.length) new vscode.SelectionRange(range)
      else new vscode.SelectionRange(range, build(index + 1))
    }
    build(0)
  }

  def register(context: vscode.ExtensionContext): Unit = {
    val provider = vscode.SelectionRangeProvider((document, positions, _) => {
      val text = document.getText()
      positions.map { position =>
        selectionRange(document, agdaSelectionRangeLogic.rangesAt(text, document.offsetAt(position).toInt))
      }
    })
    context.pushDisposable(vscode.languages.registerSelectionRangeProvider("agda", provider))
  }
}
