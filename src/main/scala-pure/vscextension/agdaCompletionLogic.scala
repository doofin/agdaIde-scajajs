package vscextension

object agdaCompletionLogic {
  private val operatorChars = "!#$%&*+-./:<=>?@\\^|~"
  private val excludedUnicodeChars = "()[]{},;\"→⇒λ"

  private def isCompletionChar(char: Char): Boolean =
    Character.isLetterOrDigit(char) ||
      char == '_' ||
      char == '\'' ||
      operatorChars.contains(char) ||
      (char > 127 && !char.isWhitespace && !excludedUnicodeChars.contains(char))

  def prefixAt(line: String, cursorOffset: Int): String = {
    val end = math.max(0, math.min(cursorOffset, line.length))
    var start = end
    while (start > 0 && isCompletionChar(line.charAt(start - 1))) start -= 1
    line.substring(start, end)
  }

  def matchingSymbols(
      contents: Vector[agdaParsing.ModuleContent],
      prefix: String
  ): Vector[agdaParsing.ModuleContent] =
    contents.filter(_.name.startsWith(prefix)).distinctBy(_.name)
}
