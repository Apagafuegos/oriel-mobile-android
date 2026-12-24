package com.oriel.vault

import java.io.File
import java.io.IOException

/** Writes a file so that it has either the old or the new content, also when the phone turns off. */
fun File.replaceBytes(bytes: ByteArray) {
    val directory = checkNotNull(parentFile)
    if (!directory.isDirectory && !directory.mkdirs()) throw IOException("No directory")
    val next = File(directory, "$name.next")
    next.outputStream().use {
        it.write(bytes)
        it.fd.sync()
    }
    if (!next.renameTo(this)) throw IOException("Not replaced")
}

/** `null` if there is no such file. */
fun File.readBytesOrNull(): ByteArray? = if (isFile) readBytes() else null

/** Encrypts with a key that never leaves this device. */
interface Sealer {
    fun seal(bytes: ByteArray): ByteArray

    /** `null` if this device cannot open it, for example because its key is gone. */
    fun open(sealed: ByteArray): ByteArray?
}
