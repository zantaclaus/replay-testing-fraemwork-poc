package replay

import java.util.Locale

object TestLocale {

  // Runs `body` as on a machine that is set to another language, and then gives the JVM its own language back.
  def under[A](locale: Locale)(body: => A): A = {
    val original = Locale.getDefault
    Locale.setDefault(locale)
    try body
    finally Locale.setDefault(original)
  }
}
