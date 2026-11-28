package replay.model

// Wraps a personal identifier (S2). It prints as a placeholder, has no JSON codec, and the logging helper refuses it.
// Only a loader that really needs the value calls `reveal`.
final class NoPrint[A] private (private val value: A) {
  def reveal: A = value

  override def toString: String = NoPrint.Placeholder

  override def equals(other: Any): Boolean = other match {
    case that: NoPrint[_] => that.reveal == value
    case _ => false
  }

  override def hashCode: Int = value.hashCode
}

object NoPrint {
  val Placeholder = "<no-print>"

  def apply[A](value: A): NoPrint[A] = new NoPrint(value)
}
