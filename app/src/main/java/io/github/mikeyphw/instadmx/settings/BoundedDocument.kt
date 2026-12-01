package io.github.mikeyphw.instadmx.settings

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Read at most limit + one sentinel byte, and never silently replace malformed UTF-8. */
internal fun readBoundedUtf8(input: InputStream, limit: Int): String {
    require(limit in 1..1024 * 1024)
    val out = ByteArrayOutputStream(minOf(limit, 4096))
    val buffer = ByteArray(minOf(limit + 1, 4096))
    while (true) {
        val count = input.read(buffer, 0, minOf(buffer.size, limit + 1 - out.size()))
        if (count < 0) break
        if (count == 0) throw IOException("Document read made no progress")
        if (count > limit - out.size()) throw IOException("Document exceeds byte limit")
        out.write(buffer, 0, count)
    }
    return Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(out.toByteArray())).toString()
}
