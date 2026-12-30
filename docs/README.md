# Semantic File Manager Docs

Product, design, and technical documentation for the on-device Semantic File Manager.

## Repo layout

| Path | What it is |
|---|---|
| `app/`, `features/`, `data/`, `libs/` | Multi-module Android codebase (Metro DI, Slack Foundry, Roborazzi). See [AGENTS.MD](../AGENTS.MD). |
| `docs/` | Product milestones, UX design, technical architecture, and implementation recipes. |

## Reading order

1. [PRODUCT](PRODUCT.md): problem, principles, V1–V4 milestones, hero features, metrics, and open decisions.
2. [DESIGN](DESIGN.md): 2-tab + floating command bar shell, progressive-speed UX, key flows, and shared component catalog.
3. [TECH](TECH.md): two-tier on-device architecture (deterministic + Gemini Nano via AICore), device support, module layout, spikes, dev commands, and key gotchas.
4. [RECIPES](RECIPES.md): implementation recipes for A2UI, ObjectBox HNSW, PDF/DOCX/OCR extraction, Share Clean flattening, WorkManager, and Android platform integrations.
5. [REVIEW_GUIDELINES](REVIEW_GUIDELINES.md): principles for reviewing PRs (architecture alignment, system design, coroutines/concurrency, data safety, and pragmatic testing).
