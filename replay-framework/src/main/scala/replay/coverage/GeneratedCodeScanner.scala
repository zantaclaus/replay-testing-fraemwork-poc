package replay.coverage

import com.google.inject.Inject
import com.google.inject.Singleton
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.Handle
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import scala.annotation.nowarn
import scala.collection.mutable

// Code the Scala compiler wrote into one class, found by reading its bytecode.
final case class GeneratedCode(
    // Lines that build the MatchError of a match that can never fail, with the number of such places on the line.
    matchErrorSites: Map[Int, Int],
    // Lines with a jump to such a place: the "no case matched" branch that is never taken.
    matchErrorJumps: Map[Int, Int],
    // Lines with a `==` between objects. scalac guards each one with a null check that usually never fires.
    nullSafeEquals: Map[Int, Int],
    // Static methods that only forward to the companion object. They exist for Java callers.
    forwarders: Set[String]
)

// JaCoCo knows the noise of the Java and Kotlin compilers, not that of scalac. This finds what it misses (R6).
@Singleton
class GeneratedCodeScanner @Inject() () {

  private val MatchError = "scala/MatchError"
  private val Module = "MODULE$"
  private val MaxHops = 4

  def scan(bytes: Array[Byte]): GeneratedCode = {
    val sites = mutable.Map.empty[Int, Int].withDefaultValue(0)
    val jumps = mutable.Map.empty[Int, Int].withDefaultValue(0)
    val nullChecks = mutable.Map.empty[Int, Int].withDefaultValue(0)
    val forwarders = mutable.Set.empty[String]
    val reader = new ClassReader(bytes)
    val companion = reader.getClassName + "$"

    reader.accept(
      new ClassVisitor(Opcodes.ASM9) {
        override def visitMethod(
            access: Int,
            name: String,
            descriptor: String,
            signature: String,
            exceptions: Array[String]
        ): MethodVisitor =
          new MethodVisitor(Opcodes.ASM9) {
            private var line = 0
            private var labelsBefore = List.empty[Label]
            private var instructions = 0
            private var startsAtCompanion = false
            private var callsCompanion = false
            private var afterIfNonNull = false
            private val jumpTargets = mutable.Buffer.empty[(Int, Label)]
            private val matchErrorLabels = mutable.Set.empty[Label]
            // A label that only holds "goto X" stands for X. scalac reaches the MatchError through such a hop.
            private val hops = mutable.Map.empty[Label, Label]

            private def instruction(): Unit = {
              instructions += 1
              labelsBefore = Nil
              afterIfNonNull = false
            }

            override def visitLineNumber(number: Int, start: Label): Unit = line = number
            override def visitLabel(label: Label): Unit = labelsBefore = label :: labelsBefore

            override def visitTypeInsn(opcode: Int, typeName: String): Unit = {
              if (opcode == Opcodes.NEW && typeName == MatchError) {
                sites(line) += 1
                matchErrorLabels ++= labelsBefore
              }
              instruction()
            }

            override def visitJumpInsn(opcode: Int, label: Label): Unit = {
              if (opcode == Opcodes.GOTO) labelsBefore.foreach(hop => hops.update(hop, label))
              else jumpTargets += line -> label
              instruction()
              afterIfNonNull = opcode == Opcodes.IFNONNULL
            }

            // Overriding a Java varargs method makes scalac add a second method, which the unused check then flags.
            @nowarn("cat=unused")
            override def visitTableSwitchInsn(min: Int, max: Int, default: Label, labels: Label*): Unit = {
              jumpTargets += line -> default
              instruction()
            }

            override def visitLookupSwitchInsn(default: Label, keys: Array[Int], labels: Array[Label]): Unit = {
              jumpTargets += line -> default
              instruction()
            }

            override def visitFieldInsn(opcode: Int, owner: String, field: String, fieldDescriptor: String): Unit = {
              if (instructions == 0 && opcode == Opcodes.GETSTATIC && owner == companion && field == Module)
                startsAtCompanion = true
              instruction()
            }

            override def visitMethodInsn(
                opcode: Int,
                owner: String,
                method: String,
                methodDescriptor: String,
                isInterface: Boolean
            ): Unit = {
              if (owner == companion && method == name) callsCompanion = true
              instruction()
            }

            // "dup, ifnonnull, pop" is how scalac starts the null branch of `a == b`. javac never writes it.
            override def visitInsn(opcode: Int): Unit = {
              if (afterIfNonNull && opcode == Opcodes.POP) nullChecks(line) += 1
              instruction()
            }
            override def visitIntInsn(opcode: Int, operand: Int): Unit = instruction()
            override def visitVarInsn(opcode: Int, variable: Int): Unit = instruction()
            override def visitLdcInsn(value: Any): Unit = instruction()
            override def visitIincInsn(variable: Int, increment: Int): Unit = instruction()
            override def visitMultiANewArrayInsn(arrayDescriptor: String, dimensions: Int): Unit = instruction()
            @nowarn("cat=unused")
            override def visitInvokeDynamicInsn(
                dynamicName: String,
                dynamicDescriptor: String,
                bootstrap: Handle,
                arguments: Object*
            ): Unit = instruction()

            private def reachesMatchError(label: Label): Boolean =
              Iterator.iterate(Option(label))(_.flatMap(hops.get)).takeWhile(_.isDefined).take(MaxHops).flatten
                .exists(matchErrorLabels.contains)

            override def visitEnd(): Unit = {
              jumpTargets.foreach { case (from, target) => if (reachesMatchError(target)) jumps(from) += 1 }
              if ((access & Opcodes.ACC_STATIC) != 0 && startsAtCompanion && callsCompanion)
                forwarders += name + descriptor
            }
          }
      },
      0
    )
    GeneratedCode(
      matchErrorSites = sites.toMap,
      matchErrorJumps = jumps.toMap,
      nullSafeEquals = nullChecks.toMap,
      forwarders = forwarders.toSet
    )
  }
}
