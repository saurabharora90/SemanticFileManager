# Ship Docs: Status

Current state of the repo relative to [PRODUCT](PRODUCT.md) and [TECH](TECH.md).

## Built

- **Toolchain & CI:** AGP 9.5.3, Gradle 9.9.4, Kotlin 2.5.0, `compileSdk 37`, Metro DI 1.6.1,
  Slack Foundry 0.37.5, Spotless, Detekt, Android Lint, Dependency Guard, and Roborazzi.
- **Core modules:** `:app`, `:libs:base` (dispatchers & qualifiers), `:libs:theme`,
  `:libs:testing:screenshot`, and `:features:browser` (initial file browser screen and
  `FileRepository`).

## In progress / next milestones

1. **Foundation:** `minSdk 31`, strip `INTERNET` and legacy storage permissions, add `:libs:model`
   pure domain models.
2. **Data layer:** `:libs:extract` (PDF via `PdfRenderer`/`PdfRendererPreV`, DOCX, TXT/MD),
   `:data:files`, `:data:embedding`, and `:data:index` (ObjectBox HNSW, `DocumentIndexer`, hybrid
   search, duplicates, deterministic deadlines & `InsightRepository`).
3. **Model spikes:** EmbeddingGemma backend (LiteRT vs ML Kit GenAI Embeddings), Gemma 4 E2B
   (LiteRT-LM) latency/RAM/A2UI exit criteria, Play AI packs, egress audit.
4. **File manager core + Insights + Ask:** full file management, custom A2UI catalog, WorkManager
   MediaStore auto-scan, notifications, Ask RAG, comparisons, and overnight enrichment.
