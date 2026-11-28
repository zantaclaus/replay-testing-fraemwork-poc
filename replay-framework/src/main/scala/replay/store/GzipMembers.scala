package replay.store

import com.google.inject.Inject
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import replay.config.ReplaySettings

// Makes gzip members with one reused deflater. Concatenated members are a valid gzip stream, which lets a pack
// line be built from payloads that were compressed the moment they arrived, without compressing anything twice.
class GzipMembers @Inject() (replaySettings: ReplaySettings) {

  private val Header: Array[Byte] = Array(0x1f, 0x8b, 8, 0, 0, 0, 0, 0, 0, 0xff).map(_.toByte)

  private val deflater = new Deflater(replaySettings.gzipLevel, true)
  private val checksum = new CRC32
  private val buffer = new Array[Byte](64 * 1024)

  def member(data: Array[Byte]): Array[Byte] = {
    val out = new ByteArrayOutputStream(data.length / 4 + 32)
    out.write(Header)
    deflater.reset()
    deflater.setInput(data)
    deflater.finish()
    Iterator.continually(deflater.deflate(buffer)).takeWhile(_ > 0).foreach(count => out.write(buffer, 0, count))
    checksum.reset()
    checksum.update(data)
    writeInt(out = out, value = checksum.getValue.toInt)
    writeInt(out = out, value = data.length)
    out.toByteArray
  }

  private def writeInt(out: ByteArrayOutputStream, value: Int): Unit =
    (0 until 4).foreach(index => out.write((value >>> (8 * index)) & 0xff))
}
