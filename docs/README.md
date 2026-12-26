# Semantic File Manager docs

Product and technical documentation for **Ship Docs** (working title; final product name is still open).

## Repo layout

| Path | What it is |
|---|---|
| `app/`, `features/`, `data/`, `libs/` | Multi-module Android codebase (Metro DI, Slack Foundry, Roborazzi). See `AGENTS.MD`. |
| `docs/` | Product, architecture, recipes, status, pitfalls, and deferred enhancements. |

## Reading order

1. [PRODUCT](PRODUCT.md): problem, target user, non-negotiable decisions, hero features, scope, metrics, roadmap.
2. [TECH](TECH.md): target architecture, on-device model stack, device support, module layout, spikes, dev commands.
3. [RECIPES](RECIPES.md): implementation recipes for A2UI, ObjectBox HNSW, PDF/DOCX extraction, background indexing, and Android integrations.
4. [STATUS](STATUS.md): current build status and next milestones.
5. [PITFALLS](PITFALLS.md): known traps across models, A2UI, indexing, extraction, and builds.
6. [ENHANCEMENTS](ENHANCEMENTS.md): deliberately deferred ideas.
