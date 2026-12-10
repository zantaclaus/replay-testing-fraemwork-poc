package replay.app.image

import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.time.Instant
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.app.TestData

class FolderImageCatalogSpec extends AnyWordSpec with Matchers {

  "FolderImageCatalog" should {
    "list every folder with an image.json and jars as one image, the newest first" in TestData.withFolder { root =>
      val older = TestData.imageFolder(
        root = root,
        folder = "one",
        repository = "demo/task-service",
        tag = "demo-1",
        jarContent = "a"
      )
      val newer = TestData.imageFolder(
        root = root,
        folder = "two",
        repository = "demo/task-service",
        tag = "demo-2",
        jarContent = "b"
      )
      Files.setLastModifiedTime(older.resolve("image.json"), FileTime.from(Instant.parse("2026-12-01T10:00:00Z")))
      Files.setLastModifiedTime(newer.resolve("image.json"), FileTime.from(Instant.parse("2026-12-02T10:00:00Z")))

      val images = new FolderImageCatalog(root).list()

      images.map(_.ref.reference) shouldBe Vector("demo/task-service:demo-2", "demo/task-service:demo-1")
      images.map(_.pushedAt) shouldBe Vector(
        Instant.parse("2026-12-02T10:00:00Z"),
        Instant.parse("2026-12-01T10:00:00Z")
      )
      images.foreach(_.ref.digest should fullyMatch regex "sha256:[0-9a-f]{64}")
    }

    "take the push time that an image.json names, and not the time of the file" in TestData.withFolder { root =>
      val first = TestData.imageFolder(root = root, folder = "one", repository = "demo/a", tag = "1", jarContent = "a")
      val second = TestData.imageFolder(root = root, folder = "two", repository = "demo/a", tag = "2", jarContent = "b")
      val third =
        TestData.imageFolder(root = root, folder = "three", repository = "demo/a", tag = "3", jarContent = "c")
      TestData.write(
        first.resolve("image.json"),
        """{"repository": "demo/a", "tag": "1", "pushedAt": "2026-12-09T14:05:00Z"}"""
      )
      TestData.write(
        second.resolve("image.json"),
        """{"repository": "demo/a", "tag": "2", "pushedAt": "2026-12-02T08:40:00Z"}"""
      )
      // The file of the first image is the oldest, and its push time is the newest.
      Files.setLastModifiedTime(first.resolve("image.json"), FileTime.from(Instant.parse("2026-11-01T00:00:00Z")))
      Files.setLastModifiedTime(second.resolve("image.json"), FileTime.from(Instant.parse("2026-11-03T00:00:00Z")))
      Files.setLastModifiedTime(third.resolve("image.json"), FileTime.from(Instant.parse("2026-12-05T11:20:00Z")))

      val images = new FolderImageCatalog(root).list()

      images.map(image => image.ref.reference -> image.pushedAt) shouldBe Vector(
        "demo/a:1" -> Instant.parse("2026-12-09T14:05:00Z"),
        "demo/a:3" -> Instant.parse("2026-12-05T11:20:00Z"),
        "demo/a:2" -> Instant.parse("2026-12-02T08:40:00Z")
      )
    }

    "give the same jars the same digest, and other jars another digest" in TestData.withFolder { root =>
      TestData.imageFolder(root = root, folder = "one", repository = "demo/a", tag = "1", jarContent = "same")
      TestData.imageFolder(root = root, folder = "two", repository = "demo/b", tag = "1", jarContent = "other")
      val catalog = new FolderImageCatalog(root)
      val before = catalog.find("demo/a:1").map(_.ref.digest)

      before shouldBe catalog.find("demo/a:1").map(_.ref.digest)
      before should not be catalog.find("demo/b:1").map(_.ref.digest)
    }

    "leave out a folder that is not an image" in TestData.withFolder { root =>
      TestData.imageFolder(root = root, folder = "good", repository = "demo/a", tag = "1", jarContent = "a")
      // No image.json, an image.json that is not JSON, no jar, a name that is not a plain name,
      // and a push time that is not a time.
      TestData.jar(file = root.resolve("no-description").resolve("lib").resolve("x.jar"), content = "x")
      TestData.write(root.resolve("broken").resolve("image.json"), "not json")
      TestData.write(root.resolve("no-jars").resolve("image.json"), """{"repository": "demo/c", "tag": "1"}""")
      TestData.imageFolder(root = root, folder = "bad-name", repository = "demo/<script>", tag = "1", jarContent = "y")
      val badTime =
        TestData.imageFolder(root = root, folder = "bad-time", repository = "demo/d", tag = "1", jarContent = "z")
      TestData.write(
        badTime.resolve("image.json"),
        """{"repository": "demo/d", "tag": "1", "pushedAt": "yesterday"}"""
      )
      TestData.write(root.resolve("a-file.txt"), "not a folder")

      new FolderImageCatalog(root).list().map(_.ref.reference) shouldBe Vector("demo/a:1")
    }

    "list nothing when its folder is not there" in TestData.withFolder { root =>
      new FolderImageCatalog(root.resolve("missing")).list() shouldBe Vector.empty
    }

    "hand out the jars of an image, and its sources when it has some" in TestData.withFolder { root =>
      val folder = TestData.imageFolder(root = root, folder = "one", repository = "demo/a", tag = "1", jarContent = "a")
      val catalog = new FolderImageCatalog(root)
      val ref = catalog.find("demo/a:1").map(_.ref).getOrElse(fail("the image is not listed"))

      catalog.files(ref) shouldBe
        Right(ImageFiles(jars = Vector(folder.resolve("lib").resolve("handlers.jar")), sourceRoot = None))

      Files.createDirectories(folder.resolve("sources"))
      catalog.files(ref).map(_.sourceRoot) shouldBe Right(Some(folder.resolve("sources")))
    }

    "refuse a tag that now names another build" in TestData.withFolder { root =>
      val folder =
        TestData.imageFolder(root = root, folder = "one", repository = "demo/a", tag = "1", jarContent = "first build")
      val catalog = new FolderImageCatalog(root)
      val first = catalog.find("demo/a:1").map(_.ref).getOrElse(fail("the image is not listed"))

      TestData.jar(file = folder.resolve("lib").resolve("handlers.jar"), content = "second build")

      catalog.files(first).swap.getOrElse("") should startWith("The image demo/a:1 with digest sha256:")
      catalog.find("demo/a:1").map(_.ref.digest) should not be Some(first.digest)
    }
  }
}
