package replay.coverage

import java.nio.file.Files
import java.nio.file.Path
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings

class SourceReaderSpec extends AnyWordSpec with Matchers {

  private val scalaRoot = Files.createTempDirectory("replay-source-spec-scala")
  private val javaRoot = Files.createTempDirectory("replay-source-spec-java")

  private def write(root: Path, file: String, lines: Vector[String]): Unit = {
    Files.createDirectories(root.resolve(file).getParent)
    Files.writeString(root.resolve(file), lines.mkString("\n"))
    ()
  }

  private val handler = Vector("package shop.task", "", "class Handler")
  private val pricingRules = Vector("package shop.pricing", "", "object Rules")
  private val shippingRules = Vector("package shop", "package shipping", "", "object Rules")
  private val helper = Vector("package shop.util;", "", "final class Helper {}")
  private val models = Vector("package shop.model", "", "final case class Order(id: String)")

  write(root = scalaRoot, file = "shop/task/Handler.scala", lines = handler)
  write(root = scalaRoot, file = "shop/pricing/Rules.scala", lines = pricingRules)
  write(root = scalaRoot, file = "shop/shipping/Rules.scala", lines = shippingRules)
  // Scala does not tie a file to the folder of its package.
  write(root = scalaRoot, file = "misc/Models.scala", lines = models)
  write(root = javaRoot, file = "shop/util/Helper.java", lines = helper)

  private val sourceReader = new SourceReader(
    TestSettings.load(Map("sourceRoots" -> s"$scalaRoot, $javaRoot, ${scalaRoot.resolve("missing")}"))
  )

  "SourceReader" should {
    "read the source of a class from any of the source roots" in {
      sourceReader.read(packageName = "shop.task", sourceFile = "Handler.scala") shouldBe handler
      sourceReader.read(packageName = "shop.util", sourceFile = "Helper.java") shouldBe helper
    }

    "pick the file of the right package when two files share a name" in {
      sourceReader.read(packageName = "shop.pricing", sourceFile = "Rules.scala") shouldBe pricingRules
      sourceReader.read(packageName = "shop.shipping", sourceFile = "Rules.scala") shouldBe shippingRules
    }

    "find a file that does not lie in the folder of its package" in {
      sourceReader.read(packageName = "shop.model", sourceFile = "Models.scala") shouldBe models
    }

    "return nothing for a file that no source root holds, or that could be either of two files" in {
      sourceReader.read(packageName = "shop.task", sourceFile = "Other.scala") shouldBe Vector.empty
      sourceReader.read(packageName = "shop.returns", sourceFile = "Rules.scala") shouldBe Vector.empty
    }
  }
}
