package vscextension

import scala.collection.mutable

object agdaSelectionRangeLogic {
  final case class OffsetRange(start: Int, end: Int) {
    def contains(offset: Int): Boolean = start <= offset && offset <= end
    def encloses(other: OffsetRange): Boolean = start <= other.start && other.end <= end
    def length: Int = end - start
  }

  private val operatorChars = "!#$%&*+-./:<=>?@\\^|~"
  private val openingDelimiters = Map('(' -> ')', '[' -> ']', '{' -> '}')

  private def isTokenChar(char: Char): Boolean =
    Character.isLetterOrDigit(char) ||
      char == '_' ||
      char == '\'' ||
      operatorChars.contains(char)

  private def tokenAt(text: String, offset: Int): Option[OffsetRange] = {
    val index =
      if (offset < text.length && isTokenChar(text.charAt(offset))) offset
      else if (
        offset > 0 &&
        (offset == text.length || text.charAt(offset).isWhitespace) &&
        isTokenChar(text.charAt(offset - 1))
      ) offset - 1
      else -1

    if (index < 0) None
    else {
      var start = index
      var end = index + 1
      while (start > 0 && isTokenChar(text.charAt(start - 1))) start -= 1
      while (end < text.length && isTokenChar(text.charAt(end))) end += 1
      Some(OffsetRange(start, end))
    }
  }

  private def matchingDelimiters(text: String): Vector[OffsetRange] = {
    val openings = mutable.ArrayBuffer.empty[(Char, Int)]
    val ranges = Vector.newBuilder[OffsetRange]
    var index = 0
    var commentDepth = 0
    var inString = false
    var escaped = false

    while (index < text.length) {
      val char = text.charAt(index)
      if (commentDepth > 0) {
        if (text.startsWith("{-", index)) {
          commentDepth += 1
          index += 2
        } else if (text.startsWith("-}", index)) {
          commentDepth -= 1
          index += 2
        } else index += 1
      } else if (inString) {
        if (escaped) escaped = false
        else if (char == '\\') escaped = true
        else if (char == '"') inString = false
        index += 1
      } else if (text.startsWith("--", index)) {
        val newline = text.indexOf('\n', index)
        index = if (newline < 0) text.length else newline + 1
      } else if (text.startsWith("{-", index)) {
        commentDepth = 1
        index += 2
      } else if (char == '"') {
        inString = true
        index += 1
      } else if (openingDelimiters.contains(char)) {
        openings += char -> index
        index += 1
      } else {
        val opening = openingDelimiters.collectFirst { case (left, right) if right == char => left }
        opening match {
          case Some(left) =>
            val matchingIndex = openings.lastIndexWhere(_._1 == left)
            if (matchingIndex >= 0) {
              ranges += OffsetRange(openings(matchingIndex)._2, index + 1)
              openings.remove(matchingIndex, openings.length - matchingIndex)
            }
          case None => ()
        }
        index += 1
      }
    }
    ranges.result()
  }

  private def lineRange(text: String, offset: Int): OffsetRange = {
    val start = text.lastIndexOf('\n', offset - 1) + 1
    val newline = text.indexOf('\n', offset)
    var end = if (newline < 0) text.length else newline
    if (end > start && text.charAt(end - 1) == '\r') end -= 1
    OffsetRange(start, end)
  }

  private def skipBlockComment(text: String, start: Int, limit: Int): Int = {
    var index = start + 2
    var depth = 1
    while (index < limit && depth > 0) {
      if (text.startsWith("{-", index)) {
        depth += 1
        index += 2
      } else if (text.startsWith("-}", index)) {
        depth -= 1
        index += 2
      } else index += 1
    }
    index
  }

  private def skipString(text: String, start: Int, limit: Int): Int = {
    var index = start + 1
    var escaped = false
    var closed = false
    while (index < limit && !closed) {
      val char = text.charAt(index)
      if (escaped) escaped = false
      else if (char == '\\') escaped = true
      else if (char == '"') closed = true
      index += 1
    }
    index
  }

  private def applicationRanges(
      text: String,
      delimiters: Vector[OffsetRange]
  ): Vector[OffsetRange] = {
    val delimitersByStart = delimiters.map(range => range.start -> range).toMap
    val applications = Vector.newBuilder[OffsetRange]

    def scan(start: Int, end: Int): Unit = {
      var atoms = Vector.empty[OffsetRange]

      def flush(): Unit = {
        if (atoms.length > 1)
          applications += OffsetRange(atoms.head.start, atoms.last.end)
        atoms = Vector.empty
      }

      var index = start
      while (index < end) {
        val char = text.charAt(index)
        if (text.startsWith("--", index)) {
          flush()
          val newline = text.indexOf('\n', index)
          index = if (newline < 0 || newline >= end) end else newline + 1
        } else if (text.startsWith("{-", index)) {
          index = skipBlockComment(text, index, end)
        } else if (char == '"') {
          val stringEnd = skipString(text, index, end)
          atoms :+= OffsetRange(index, stringEnd)
          index = stringEnd
        } else if (char == '\n') {
          flush()
          index += 1
        } else if (char.isWhitespace) {
          index += 1
        } else if (openingDelimiters.contains(char)) {
          delimitersByStart.get(index) match {
            case Some(enclosure) if enclosure.end <= end =>
              scan(index + 1, enclosure.end - 1)
              atoms :+= enclosure
              index = enclosure.end
            case _ =>
              flush()
              index += 1
          }
        } else if (isTokenChar(char)) {
          var tokenEnd = index + 1
          while (tokenEnd < end && isTokenChar(text.charAt(tokenEnd))) tokenEnd += 1
          val token = text.substring(index, tokenEnd)
          if (token.exists(c => Character.isLetterOrDigit(c) || c == '_' || c == '\'') || token == "?")
            atoms :+= OffsetRange(index, tokenEnd)
          else flush()
          index = tokenEnd
        } else {
          flush()
          index += 1
        }
      }
      flush()
    }

    scan(0, text.length)
    applications.result()
  }

  private def appendEnclosing(ranges: Vector[OffsetRange], candidate: OffsetRange): Vector[OffsetRange] =
    if (
      ranges.lastOption.forall(candidate.encloses) &&
      ranges.lastOption.forall(_ != candidate)
    ) ranges :+ candidate
    else ranges

  def rangesAt(text: String, cursorOffset: Int): Vector[OffsetRange] = {
    val offset = math.max(0, math.min(cursorOffset, text.length))
    val delimiters = matchingDelimiters(text)
    val enclosures = delimiters
      .filter(_.contains(offset))
      .sortBy(_.length)

    val enclosingRanges = enclosures.flatMap { enclosure =>
      val contents = OffsetRange(enclosure.start + 1, enclosure.end - 1)
      if (contents.start < contents.end && contents.contains(offset))
        Vector(contents, enclosure)
      else Vector(enclosure)
    }.toVector
    val applications = applicationRanges(text, delimiters)
      .filter(_.contains(offset))
      .sortBy(_.length)
    val candidates = tokenAt(text, offset).toVector ++
      (enclosingRanges ++ applications).distinct.sortBy(_.length)

    val nested = candidates.distinct.foldLeft(Vector.empty[OffsetRange]) { (ranges, candidate) =>
      if (candidate.contains(offset)) appendEnclosing(ranges, candidate)
      else ranges
    }
    val withLine = appendEnclosing(nested, lineRange(text, offset))
    val withDocument = appendEnclosing(withLine, OffsetRange(0, text.length))
    if (withDocument.nonEmpty) withDocument else Vector(OffsetRange(offset, offset))
  }
}
