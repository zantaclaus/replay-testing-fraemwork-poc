package replay.store

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec

// Written last. A pack without a manifest does not exist, so a crash can never leave a pack that looks complete.
final case class PackManifest(
    schemaVersion: Int,
    agent: String,
    hour: String,
    runs: Long,
    rawBytes: Long,
    packBytes: Long,
    queries: Long,
    syncMs: Long,
    createdAt: String
) {
  def compressionRatio: Double = if (packBytes > 0) rawBytes.toDouble / packBytes else 0.0
}

object PackManifest {
  val SchemaVersion = 1

  implicit val codec: Codec[PackManifest] = deriveCodec
}
