package vscextension

class agdaSelectionRangesSuite extends munit.FunSuite {
  import agdaSelectionRangeLogic.OffsetRange

  test("expands from a token through nested delimiters to the line") {
    val source = "f = (x + (y))"
    val cursor = source.indexOf('y')
    val innerOpen = source.lastIndexOf('(', cursor)
    val innerClose = source.indexOf(')', cursor)
    val outerOpen = source.indexOf('(')
    val outerClose = source.lastIndexOf(')')

    assertEquals(
      agdaSelectionRangeLogic.rangesAt(source, cursor),
      Vector(
        OffsetRange(cursor, cursor + 1),
        OffsetRange(innerOpen, innerClose + 1),
        OffsetRange(outerOpen + 1, outerClose),
        OffsetRange(outerOpen, outerClose + 1),
        OffsetRange(0, source.length)
      )
    )
  }

  test("does not treat delimiters inside strings or nested comments as syntax") {
    val source = """f = "ignored )" {- outer ( {- nested ) -} -} (x)"""
    val cursor = source.indexOf('x')
    val open = source.lastIndexOf('(', cursor)
    val close = source.indexOf(')', cursor)

    assertEquals(
      agdaSelectionRangeLogic.rangesAt(source, cursor),
      Vector(
        OffsetRange(cursor, cursor + 1),
        OffsetRange(open, close + 1),
        OffsetRange(0, source.length)
      )
    )
  }

  test("falls back to the line for unmatched delimiters and whitespace") {
    val source = "f = (x"
    val cursor = source.indexOf('x')

    assertEquals(
      agdaSelectionRangeLogic.rangesAt(source, cursor),
      Vector(OffsetRange(cursor, cursor + 1), OffsetRange(0, source.length))
    )
    assertEquals(
      agdaSelectionRangeLogic.rangesAt(source, source.indexOf('(') - 1),
      Vector(OffsetRange(0, source.length))
    )
  }
}
