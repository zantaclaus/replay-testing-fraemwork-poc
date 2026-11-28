package replay.coverage.fixture

// Code for the coverage specs to measure. It holds every kind of compiler-generated code the gap list must ignore:
// case classes, a match that cannot fail, a `==` between objects, a default argument and a companion forwarder.
sealed trait Shape

final case class Circle(radius: Int) extends Shape

final case class Square(side: Int) extends Shape

class ShapeMath {

  def area(shape: Shape): Int = shape match {
    case Circle(radius) => 3 * radius * radius
    case Square(side) => side * side
  }

  def sameShape(left: Shape, right: Shape): Boolean = left == right

  def label(shape: Shape, loud: Boolean = false): String =
    if (loud) shape.toString.toUpperCase
    else "shape"

  def unused(): Int = 42
}

object ShapeMath {
  def twice(value: Int): Int = value * 2
}

// What the spec runs. It never takes the quiet branch of `label` and never calls `unused`.
object ShapeDriver {

  def run(): Int = {
    val math = new ShapeMath
    val areas = math.area(Circle(2)) + math.area(Square(3))
    val same = math.sameShape(Circle(1), Circle(1))
    val different = math.sameShape(Circle(1), Square(1))
    if (same && different) areas
    else areas + math.label(Circle(1), loud = true).length + ShapeMath.twice(1)
  }
}
