# Ship Docs: Later / Enhancements

Ideas deliberately deferred from v1. Each must keep the core promise from [PRODUCT](PRODUCT.md):
nothing leaves the phone without the user's explicit action.

## Share with Gemini (external AppFunctions)
- Expose selected read-only tools via Android 16+ AppFunctions so the Gemini assistant can query
  the local index (`searchDocuments`, `getUpcomingDates`, `getStorageSavings`, `shareDocument`).
- **Why deferred:** Gemini is cloud-backed, so any text returned by our tools is effectively
  uploaded, conflicting with "no uploads" in v1.
- **If we add it later:**
  - off by default, behind an explicit per-user opt-in with clear disclosure
  - scoped to metadata and short snippets, or to user-chosen folders
  - a visible "Shared with Gemini" settings section
  - deletion always stays in-app behind confirmation

## Cloud sources (Drive, Gmail, Adobe)
- Indexing cloud-only documents requires network access and accounts.
- Only reconsider as an explicit, per-source opt-in that pulls files locally (never uploads),
  ideally without requiring the app itself to hold `INTERNET` (for example, via the system file
  picker or saving files to the phone).

## Lighter / mid-range device support
- v1 hardware-gates on devices able to run Gemma 4 E2B smoothly. Revisit if smaller models become
  strong enough for a lighter tier.
