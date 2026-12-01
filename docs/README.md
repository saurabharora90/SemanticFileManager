# Semantic File Manager docs

The product plan for this repo. The working title in the docs is **Ship Docs**, the name of the
Android Dev Summit 2026 prototype; the product name is still open.

## Repo layout

| Path | What it is |
|---|---|
| `app/`, `features/`, `libs/` | **Production codebase**: multi-module, Metro DI, Slack Foundry, Roborazzi. See `AGENTS.MD`. |
| `docs/` | These docs. |

## Reading order

1. [PRODUCT](PRODUCT.md): problem, user, decisions, hero features, scope, metrics, roadmap.
2. [TECH](TECH.md): target architecture, on-device model stack, current codebase, versions,
   build/run/device setup, spikes.
3. [RECIPES](RECIPES.md): working setups from the prototype (AppFunctions, Nano agent, A2UI,
   ObjectBox HNSW, extraction, background indexing). The prototype code itself isn't in this repo.
4. [STATUS](STATUS.md): what's built, what's verified on device, gaps to v1, debt.
5. [PITFALLS](PITFALLS.md): traps we already hit (agent, A2UI, index, build, device).
6. [ENHANCEMENTS](ENHANCEMENTS.md): deliberately deferred ideas.
