package sample.agent.pricing

import com.google.inject.Inject
import com.google.inject.Singleton
import scala.math.BigDecimal.RoundingMode

@Singleton
class PriceCalculator @Inject() () {

  // The legacy agent cut the total off after two decimals. The new path rounds half up: an approved change.
  def total(unitPrice: BigDecimal, units: Int): BigDecimal =
    (unitPrice * units).setScale(2, RoundingMode.HALF_UP)
}
