package replay.coverage

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scala.util.Using

class GeneratedCodeScannerSpec extends AnyWordSpec with Matchers {

  private def bytesOf(name: String): Array[Byte] =
    Using.resource(getClass.getResourceAsStream(s"/${name.replace('.', '/')}.class"))(_.readAllBytes())

  "GeneratedCodeScanner" should {
    "find the code scalac adds to a class" in {
      val found = new GeneratedCodeScanner().scan(bytesOf("replay.coverage.fixture.ShapeMath"))

      // One match that cannot fail, reached by one jump; one `==` between objects; one forwarder to the companion.
      (found.matchErrorSites.values.sum, found.matchErrorJumps.values.sum, found.nullSafeEquals.values.sum) shouldBe ((
        1,
        1,
        1
      ))
      found.forwarders shouldBe Set("twice(I)I")
    }

    "find nothing in a class without such code" in {
      new GeneratedCodeScanner().scan(bytesOf("replay.coverage.fixture.Shape")) shouldBe
        GeneratedCode(
          matchErrorSites = Map.empty,
          matchErrorJumps = Map.empty,
          nullSafeEquals = Map.empty,
          forwarders = Set.empty
        )
    }
  }
}
