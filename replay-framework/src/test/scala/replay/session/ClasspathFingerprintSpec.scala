package replay.session

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class ClasspathFingerprintSpec extends AnyWordSpec with Matchers {

  private val ClasspathProperty = "java.class.path"

  private val fingerprint = new ClasspathFingerprint

  // A folder of classes and a jar, as a build puts them on the classpath of a replay.
  private final class Classpath {
    private val root = Files.createTempDirectory("replay-fingerprint-spec")
    val classes: Path = Files.createDirectories(root.resolve("classes"))
    val jar: Path = Files.writeString(root.resolve("lib.jar"), "three")
    Files.createDirectories(classes.resolve("agent"))
    Files.writeString(classes.resolve("agent").resolve("Pricing.class"), "one")
    Files.writeString(classes.resolve("rules.conf"), "two")

    val missing: Path = root.resolve("not-built")
  }

  // The fingerprint reads the classpath of its JVM. Here it reads `entries` instead, and the JVM gets its own back.
  private def fingerprintOf(entries: Vector[Path]): String = {
    val original = System.getProperty(ClasspathProperty)
    System.setProperty(ClasspathProperty, entries.mkString(File.pathSeparator))
    try fingerprint.compute()
    finally {
      System.setProperty(ClasspathProperty, original)
      ()
    }
  }

  // The SHA-256 of the files in this order. Each file gives the length of its name, its name, the length of its
  // content and its content.
  private def sha256(files: Vector[(String, String)]): String = {
    val digest = MessageDigest.getInstance("SHA-256")
    files.foreach { case (name, content) =>
      val nameBytes = name.getBytes(StandardCharsets.UTF_8)
      val contentBytes = content.getBytes(StandardCharsets.UTF_8)
      digest.update(ByteBuffer.allocate(4).putInt(nameBytes.length).array())
      digest.update(nameBytes)
      digest.update(ByteBuffer.allocate(8).putLong(contentBytes.length.toLong).array())
      digest.update(contentBytes)
    }
    digest.digest().map(byte => f"$byte%02x").mkString
  }

  "ClasspathFingerprint" should {
    "be the SHA-256 of the name and the bytes of every file on the classpath, whatever the order of its entries" in {
      val classpath = new Classpath
      val pricing = Path.of("agent", "Pricing.class").toString
      // The folder first, file by file in the order of their names, then the jar.
      val expected = sha256(Vector(pricing -> "one", "rules.conf" -> "two", "lib.jar" -> "three"))

      fingerprintOf(Vector(classpath.classes, classpath.jar)) shouldBe expected
      fingerprintOf(Vector(classpath.jar, classpath.classes)) shouldBe expected
    }

    "tell two sets of files apart whose names and contents run together to the same text" in {
      val root = Files.createTempDirectory("replay-fingerprint-spec-same-text")
      val first = Files.createDirectories(root.resolve("first"))
      val second = Files.createDirectories(root.resolve("second"))
      Files.writeString(first.resolve("ab"), "c")
      Files.writeString(second.resolve("a"), "bc")

      fingerprintOf(Vector(first)) should not be fingerprintOf(Vector(second))
    }

    "change when a file on the classpath changes, gets another name or is new" in {
      val classpath = new Classpath
      val entries = Vector(classpath.classes, classpath.jar)
      val unchanged = fingerprintOf(entries)

      Files.writeString(classpath.classes.resolve("rules.conf"), "2")
      val changed = fingerprintOf(entries)
      Files.move(classpath.classes.resolve("rules.conf"), classpath.classes.resolve("rules.json"))
      val renamed = fingerprintOf(entries)
      Files.writeString(classpath.classes.resolve("extra.conf"), "")
      val added = fingerprintOf(entries)

      Vector(unchanged, changed, renamed, added).distinct.size shouldBe 4
    }

    "leave out a classpath entry that is not there" in {
      val classpath = new Classpath

      fingerprintOf(Vector(classpath.classes, classpath.missing, classpath.jar)) shouldBe
        fingerprintOf(Vector(classpath.classes, classpath.jar))
    }

    "give the classpath of this JVM the same fingerprint every time" in {
      val computed = Vector.fill(2)(fingerprint.compute())

      computed.distinct.size shouldBe 1
      computed.head should fullyMatch regex "[0-9a-f]{64}"
    }
  }
}
