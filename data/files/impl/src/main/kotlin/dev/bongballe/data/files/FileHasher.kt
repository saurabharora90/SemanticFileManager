package dev.bongballe.data.files

import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest

internal class FileHasher {

  fun sha256Hex(file: File): String {
    if (!file.isFile) {
      throw FileNotFoundException("File not found: ${file.path}")
    }
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(BUFFER_SIZE)
    file.inputStream().use { input ->
      while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        digest.update(buffer, 0, read)
      }
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
  }

  private companion object {
    const val BUFFER_SIZE = 64 * 1024
  }
}
