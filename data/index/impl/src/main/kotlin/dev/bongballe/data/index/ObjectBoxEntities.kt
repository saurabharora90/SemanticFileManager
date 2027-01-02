package dev.bongballe.data.index

import io.objectbox.annotation.Entity
import io.objectbox.annotation.HnswIndex
import io.objectbox.annotation.Id
import io.objectbox.annotation.Index
import io.objectbox.annotation.Unique
import io.objectbox.annotation.VectorDistanceType

@Entity
internal class FingerprintEntity(@Id var id: Long = 0, var json: String = "")

@Entity
internal class DocumentEntity(
  @Id var id: Long = 0,
  @Unique @Index var relativePath: String = "",
  var metadataJson: String = "",
  var documentVector: FloatArray? = null,
  var extractedNumbersJson: String = "[]",
  @Index var lastModifiedEpochMillis: Long = 0L,
  @Index var isTrashed: Boolean = false,
)

@Entity
internal class ChunkEntity(
  @Id var id: Long = 0,
  @Index var documentPath: String = "",
  var pageNumber: Int = 1,
  @Index var chunkIndex: Int = 0,
  var text: String = "",
  var searchText: String = "",
)

@Entity
internal class ChunkVectorEntity(
  @Id var id: Long = 0,
  @Index var chunkId: Long = 0,
  @Index var documentPath: String = "",
  @HnswIndex(dimensions = EMBEDDING_DIMENSIONS, distanceType = VectorDistanceType.COSINE)
  var vector: FloatArray? = null,
) {
  internal companion object {
    const val EMBEDDING_DIMENSIONS = 256L
  }
}

@Entity
internal class InsightEntity(@Id var id: Long = 0, @Unique @Index var insightId: String = "", var json: String = "")

@Entity
internal class DossierEntity(@Id var id: Long = 0, @Unique @Index var dossierId: String = "", var json: String = "")
