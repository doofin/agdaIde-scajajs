package vscextension

class agdaCompletionLogicSuite extends munit.FunSuite {
  test("extracts word and Unicode operator prefixes") {
    assertEquals(agdaCompletionLogic.prefixAt("nind zc", 4), "nind")
    assertEquals(agdaCompletionLogic.prefixAt("x ⊔_", 4), "⊔_")
  }

  test("filters completion names by their exact prefix") {
    val contents = Vector(
      agdaParsing.ModuleContent("identity", "Nat → Nat"),
      agdaParsing.ModuleContent("id", "A → A"),
      agdaParsing.ModuleContent("zero", "Nat")
    )

    assertEquals(
      agdaCompletionLogic.matchingSymbols(contents, "id"),
      contents.take(2)
    )
  }
}
