package dev.bongballe.data.files

import java.io.File

interface StorageRootProvider {
  val externalStorageRoot: File
  val trashDirectory: File
}
