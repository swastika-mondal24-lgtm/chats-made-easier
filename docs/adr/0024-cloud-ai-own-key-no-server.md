# ADR 0024: Optional cloud AI with the person's own key, no server

Status: Accepted (Phase 2, step 14a)

## Context

Swastika asked to "start building the setup for internet connection and
Claude/Gemini/ChatGPT API". She approved the design with one change: "Give an
option to user to send masked or unmasked". After the server trade-offs were
explained, she chose: "okay go without server".

Until now the app had no INTERNET permission (ADR 0007), and CI failed if any
permission appeared. PRIVACY_DESIGN planned cloud AI for Phase 3, behind a
proxy that holds the API key.

## Decision

### Shape

- Cloud AI is **off by default**. With it off, nothing opens a connection and
  the app behaves exactly as before.
- **No server.** Requests go from the phone straight to the provider, with
  the person's own API key. No server of ours sees the chat, the key or the
  reply, and there is nothing of ours to run, pay for or secure.
- A new JVM module, `:core:cloud`, holds everything network-related:
  - The provider list, with one allowed host per provider.
  - A transport that refuses anything but HTTPS to those hosts.
  - A Claude client.
  - The outgoing privacy check.
  - `CloudGenerator`, which implements the same `TextGenerator` interface the
    on-device model uses. Every Assist feature works with either model
    unchanged.
- Claude and Gemini are both available. Swastika asked for Gemini quickly
  because it has a free tier. ChatGPT follows as one more small adapter of
  the same shape (a request builder and a stream reader).

### The Gemini request

- `models/gemini-3.8-flash:streamGenerateContent?alt=sse`. This is the Flash
  model in Google's quickstart, and it has a free tier.
- The key goes in the `x-goog-api-key` header, never in the URL.
- `systemInstruction` carries the shared rules. Temperature and length are
  left at Google's defaults.
- Parts marked `thought: true` are skipped. A `finishReason` of STOP or
  MAX_TOKENS ends normally. Any other reason, or a `blockReason`, means the
  model declined.
- **Free tier:** Google's pricing page says free-tier prompts and replies are
  used to improve Google's products, and paid-tier ones are not. The app
  cannot tell which tier a key is on. So the settings card and the consent
  dialog always say this when Gemini is chosen, and recommend masked
  sending.
- Google's newer Interactions API is labelled "recommended".
  `streamGenerateContent` is documented and not deprecated, and has the
  simpler streaming shape. Move to Interactions if Google deprecates it.

### What is sent

- **Masked (default):** exactly what the on-device model sees. Names,
  numbers, links and emails are tags like PERSON_2.
- **Unmasked (opt-in):** real names and links are put back in before sending.
  The reply is turned back into tags on arrival, so every reader in
  `:core:assist` works unchanged. Phone numbers, emails, IDs and other secrets
  stay masked in this mode too, because the app never keeps their originals.
  Choosing it needs a second confirmation that names what is sent.
- **The outgoing check:** in both modes, the independent residual scanner
  (step 6) reads the whole masked prompt with its OUTBOUND policy. Any HIGH or
  CRITICAL finding stops the request, and so does a scanner failure. This
  covers the person's typed question, which is never masked, and "Keep as it
  is" text (ADR 0021, T35). Lower findings are allowed; the reason is under
  Consequences.
- **Consent:** before the first request on each open chat, a dialog names the
  provider and what is sent. Nothing is sent on "No". A badge
  ("Cloud: Claude, masked") replaces "On device" while a cloud model is in use.
  This applies to saved chats as well: the question comes again each time a
  chat is opened.

### The key

- The key is stored in `ApiKeyVault` (`:core:storage`):
  - AES-256-GCM, sealed by a Keystore key in its own alias namespace. The key
    is in StrongBox when the phone has it, otherwise the TEE.
  - The provider name is the GCM additional data, so a key file moved to
    another provider does not open.
  - Kept in `noBackupFilesDir`, so it is never backed up.
- The key is never shown again after saving and never logged. It is sent
  only in the `x-api-key` header, to the provider's host.
- "Delete key" removes it and turns cloud AI off.

### The Claude request

- Model `claude-opus-5-5`, streamed, with adaptive thinking.
- `effort` is "low" for drafts and "medium" otherwise. No temperature: the
  API version `2026-10-21` refuses sampling settings.
- `fallbacks: "default"` (beta `server-side-fallback-2026-07-01`). When the
  safety classifier declines a harmless request, Anthropic answers it with
  its recommended fallback model on the same stream. A final
  `stop_reason: "refusal"` becomes "The cloud model declined".

### Network rules

- INTERNET is the only new permission. `tools/ci/check_permissions.sh` allows
  exactly it and fails on any other.
- `network_security_config.xml`:
  - No plain HTTP.
  - Only the system's certificate authorities are trusted, so a user-added
    "inspection" CA cannot read traffic.
- Redirects are not followed, so a reply cannot send the key elsewhere.
- No caching, and no analytics or telemetry. No third-party HTTP or JSON
  library: the module uses the JDK's `HttpsURLConnection` and a 200-line JSON
  reader with depth and size limits.

## Alternatives considered

- **A proxy server holding one app key** (the earlier plan):
  - Benefits: no key setup for users, rate limits, and the ability to change
    providers without an app update.
  - Costs: a service to run and pay for, and a place where every chat passes
    through.
  - Swastika chose no server.
- **The official Anthropic Java SDK:** it adds OkHttp, Jackson and Kotlin
  reflection to an app whose rule is no new third-party libraries. One
  endpoint does not justify that. If the app later needs tool use, files or
  batches, switch to the SDK and record it in a new ADR.
- **Certificate pinning:** pins break when the provider rotates certificates,
  and that would lock users out until an app update. System CAs only, plus the
  host allow list, gives most of the protection without that risk.
- **Unmasked by default:** rejected. Masked is the default and unmasked is a
  confirmed opt-in, as Swastika asked.

## Consequences

- The "no internet" promise is now "no internet unless you turn on cloud AI".
  The home screen and PRIVACY_DESIGN say so.
- What the provider does with requests is governed by the provider's terms,
  not by this app. The consent dialog says so.
- Allowing lower findings through the outgoing check is a trade-off. The
  OUTBOUND policy rates many words that merely might be names as LOW or
  MEDIUM, and blocking on those would stop almost every prompt. Those messages
  already passed the import review.
- With unmasked mode on, a person mentioned by a nickname the app never
  learned is sent as written. This was always true of mask misses (T32) and
  is now also true for the cloud provider. THREAT_MODEL T39 to T42 record the
  new risks.
