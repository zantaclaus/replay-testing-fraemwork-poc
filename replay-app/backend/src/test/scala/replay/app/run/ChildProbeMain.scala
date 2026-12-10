package replay.app.run

import java.time.ZoneId

// What the child JVMs of LocalChildJvmSpec run. It prints what it was given. With "fail" it ends with an error,
// and with "wait" it stays until it is stopped.
object ChildProbeMain {

  val FailExit = 7

  private val WaitMillis = 120000L

  def main(arguments: Array[String]): Unit = {
    println(s"zone ${ZoneId.systemDefault().getId}")
    println(s"arguments ${arguments.mkString(" ")}")
    Console.out.flush()
    if (arguments.contains("fail")) sys.exit(FailExit)
    if (arguments.contains("wait")) Thread.sleep(WaitMillis)
  }
}
