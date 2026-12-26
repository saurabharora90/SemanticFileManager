package dev.bongballe.data.index

import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.Dossier
import dev.zacsweers.metro.Inject
import java.util.Locale

/**
 * Deterministic Living Dossier builder: groups documents into life binders without moving files
 * on disk, using category keyword anchors plus embedding similarity clustering, while preserving
 * user-pinned and user-renamed dossiers across re-indexing.
 */
@Inject
internal class DossierClusterer {

  internal fun buildDossiers(
    documents: List<IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
    existingDossiers: List<Dossier>,
    similarityThreshold: Float = DEFAULT_SIMILARITY_THRESHOLD,
  ): List<Dossier> {
    val active = documents.filter { !it.metadata.isTrashed }
    if (active.isEmpty()) return emptyList()

    val existingById = existingDossiers.associateBy { it.id }
    val buckets = LinkedHashMap<String, MutableList<DocumentId>>()
    val uncategorized = mutableListOf<IndexedDocument>()

    for (doc in active) {
      val sampleText = buildString {
        append(doc.metadata.displayName)
        append(' ')
        chunksByDoc[doc.metadata.id]?.take(2)?.forEach {
          append(it.chunk.text)
          append(' ')
        }
      }.lowercase(Locale.US)

      val category = CATEGORY_RULES
        .map { (name, regexes) -> name to regexes.count { it.containsMatchIn(sampleText) } }
        .filter { (_, hits) -> hits > 0 }
        .maxByOrNull { (_, hits) -> hits }
        ?.first

      if (category != null) {
        buckets.getOrPut(category) { mutableListOf() }.add(doc.metadata.id)
      } else {
        uncategorized.add(doc)
      }
    }

    val result = mutableListOf<Dossier>()
    for ((categoryName, ids) in buckets) {
      val dossierId = "dossier:${categoryName.lowercase(Locale.US)}"
      val previous = existingById[dossierId]
      result.add(
        Dossier(
          id = dossierId,
          name = if (previous?.isUserRenamed == true) previous.name else categoryName,
          documentIds = ids,
          isPinned = previous?.isPinned ?: false,
          isUserRenamed = previous?.isUserRenamed ?: false,
        ),
      )
    }

    // Group remaining uncategorized documents by vector similarity when vectors exist.
    val assigned = HashSet<DocumentId>()
    var clusterIndex = 1
    for (i in uncategorized.indices) {
      val seed = uncategorized[i]
      if (seed.metadata.id in assigned) continue
      val members = mutableListOf(seed.metadata.id)
      assigned.add(seed.metadata.id)

      val seedVec = seed.documentVector
      if (seedVec != null) {
        for (j in i + 1 until uncategorized.size) {
          val candidate = uncategorized[j]
          val candVec = candidate.documentVector
          if (candidate.metadata.id !in assigned &&
            candVec != null &&
            VectorMath.cosineSimilarity(seedVec, candVec) >= similarityThreshold
          ) {
            members.add(candidate.metadata.id)
            assigned.add(candidate.metadata.id)
          }
        }
      }

      val dossierId = "dossier:cluster-$clusterIndex"
      val previous = existingById[dossierId]
      val defaultName = if (members.size == 1) "General" else "Documents $clusterIndex"
      result.add(
        Dossier(
          id = dossierId,
          name = if (previous?.isUserRenamed == true) previous.name else defaultName,
          documentIds = members,
          isPinned = previous?.isPinned ?: false,
          isUserRenamed = previous?.isUserRenamed ?: false,
        ),
      )
      clusterIndex++
    }

    return result
  }

  private companion object {
    const val DEFAULT_SIMILARITY_THRESHOLD = 0.72f

    fun words(vararg terms: String): List<Regex> =
      terms.map { term -> Regex("\\b${Regex.escape(term)}\\b") }

    val CATEGORY_RULES: List<Pair<String, List<Regex>>> = listOf(
      "Apartment" to words("lease", "rent", "landlord", "tenant", "apartment", "mortgage", "utility", "electric"),
      "Taxes" to words("w-2", "1099", "tax", "irs", "withholding", "deduction"),
      "Insurance" to words("insurance", "policy", "deductible", "premium", "coverage", "claim"),
      "Health" to words("prescription", "medical", "doctor", "clinic", "hospital", "dental", "lab", "cholesterol"),
      "Car" to words("vehicle", "auto", "registration", "dmv", "oil change", "odometer", "vin", "honda"),
      "Travel" to words("boarding pass", "flight", "hotel", "itinerary", "passport", "visa", "reservation"),
      "Finance" to words("bank", "statement", "invoice", "payroll", "pay stub", "salary", "earnings", "checking"),
    )
  }
}
