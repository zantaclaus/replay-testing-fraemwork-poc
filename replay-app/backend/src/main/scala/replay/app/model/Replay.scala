package replay.app.model

import java.time.Instant

// One image, named the way a registry names it. A tag can move to another build, the digest cannot.
final case class ImageRef(
    repository: String,
    tag: String,
    digest: String
) {
  def reference: String = s"$repository:$tag"
}

// One replay of one task handler: what was asked, where it stands, and the counts once it is done.
final case class Replay(
    id: String,
    image: ImageRef,
    handler: String,
    window: ReplayWindow,
    state: ReplayState,
    failure: Option[String],
    createdAt: Instant,
    startedAt: Option[Instant],
    finishedAt: Option[Instant],
    totals: Option[VerdictCounts]
)
