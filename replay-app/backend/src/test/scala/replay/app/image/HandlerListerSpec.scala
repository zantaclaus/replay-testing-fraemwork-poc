package replay.app.image

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.app.TestData
import replay.app.run.FakeChildJvm

class HandlerListerSpec extends AnyWordSpec with Matchers {

  private def withLister[A](printed: Either[String, Vector[String]])(
      work: (HandlerLister, FolderImageCatalog, FakeChildJvm) => A
  ): A =
    TestData.withFolder { home =>
      val config = TestData.config(home)
      TestData.imageFolder(
        root = config.imagesRoot,
        folder = "demo-1",
        repository = "demo/a",
        tag = "1",
        jarContent = "a"
      )
      val catalog = new FolderImageCatalog(config.imagesRoot)
      val childJvm = new FakeChildJvm(printed = printed)
      val lister =
        new HandlerLister(
          imageCatalog = catalog,
          childJvm = childJvm,
          runtimeLib = config.runtimeLib,
          workDirectory = home
        )
      work(lister, catalog, childJvm)
    }

  "HandlerLister" should {
    "take the adapter lines that the child printed, in the order of the names" in
      withLister(Right(Vector("some other line", "adapter order-pricing", "adapter address-check", ""))) {
        (lister, catalog, _) =>
          lister.handlers(catalog.list().head.ref) shouldBe Right(Vector("address-check", "order-pricing"))
      }

    "leave out a name that is not a plain name" in
      withLister(
        Right(Vector("adapter good", "adapter ../../etc", "adapter two words", "adapter --flag", "adapter "))
      ) {
        (lister, catalog, _) =>
          lister.handlers(catalog.list().head.ref) shouldBe Right(Vector("good"))
      }

    "start the lister on the jars of the framework and of the image" in
      withLister(Right(Vector("adapter fixture"))) { (lister, catalog, childJvm) =>
        lister.handlers(catalog.list().head.ref)

        childJvm.listed.map(_.classpath.map(_.getFileName.toString)) shouldBe Vector(Vector(
          "framework.jar",
          "handlers.jar"
        ))
      }

    "ask an image only once" in withLister(Right(Vector("adapter fixture"))) { (lister, catalog, childJvm) =>
      val ref = catalog.list().head.ref

      lister.handlers(ref) shouldBe Right(Vector("fixture"))
      lister.handlers(ref) shouldBe Right(Vector("fixture"))

      childJvm.listed.size shouldBe 1
    }

    "pass on why the child failed, and ask again the next time" in
      withLister(Left("the lister ended with exit code 1")) { (lister, catalog, childJvm) =>
        val ref = catalog.list().head.ref

        lister.handlers(ref) shouldBe Left("the lister ended with exit code 1")
        lister.handlers(ref) shouldBe Left("the lister ended with exit code 1")

        childJvm.listed.size shouldBe 2
      }
  }
}
