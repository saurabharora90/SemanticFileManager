# Ship Docs: Later / Enhancements

Ideas we're deliberately **not** doing in v1. Each must keep the core promise from
[PRODUCT](PRODUCT.md): nothing leaves the phone without the user's explicit action.

## Share with Gemini (external AppFunctions)
- Make selected tools public again so the Gemini assistant can use them: `searchDocuments`,
  `getUpcomingDates`, `getStorageSavings`, `getSuggestions`, `shareDocument`.
- **Why deferred:** Gemini's model is cloud-backed, so any text our tools return is effectively
  uploaded. That conflicts with "no uploads".
- **If we do it:**
  - off by default, an explicit per-user opt-in with clear disclosure
  - scope it to metadata and short snippets, or to user-chosen folders
  - a visible "Shared with Gemini" settings section
  - deletion stays in-app behind confirmation
- Built and verified in the prototype: registration, public vs self-only enforcement
  ("Execution denied" for external callers), `shareDocument` returning a share-sheet PendingIntent.
- Blocked on Gemini AppFunctions leaving private preview.

## Cloud sources (Drive, Gmail, Adobe)
- Users expect documents that live in cloud apps. Indexing them needs network access and accounts.
- Only reconsider as an explicit, per-source opt-in that downloads to the phone (never uploads),
  and only if it doesn't require the app itself to hold `INTERNET` (e.g. via the system file
  picker or the user saving files locally).

## Mid-range device support
- v1 targets premium devices only. Revisit when the spikes show what Gemma and EmbeddingGemma need,
  or when Nano-only capability is good enough for a lighter tier.
