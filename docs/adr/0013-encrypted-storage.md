# 0013. Encrypted storage: Room 3 on SQLCipher, Keystore-wrapped key, fail closed

- Status: Accepted (step 8a; step 8b adds the repository)
- Date: 2026-12-12

## Context

Saved chats must live on the phone, encrypted at rest (ADR 0004, THREAT_MODEL
T4). Only verified, masked messages may be stored. The step 8 review agreed
with the direction (Room 3, SQLCipher, Keystore, verified-only saving) but
asked for a production storage contract: what happens when a key is missing
or invalidated, how deletion really behaves, and proof on Android that the
database is encrypted.

## Options considered

1. **Room 2 with SQLCipher's SupportSQLite factory.** Works, but Room 3 is the
   current line and removed that API; we would migrate soon.
2. **Hand-written SQL on SQLCipher, no Room.** No compile-time query checks,
   and the database layer is where mistakes cost most.
3. **Encrypted files per chat (no database).** No queries; the chat list,
   statistics and search (step 10) need them.
4. **Room 3.0.3 on SQLCipher 4.21.0 through the androidx.sqlite driver API,
   a random database key wrapped by an Android Keystore AES-GCM key, and a
   key lifecycle that fails closed.**

## Decision

Option 4.

- **Envelope encryption.** A random 32-byte database key (DEK), made when the
  person first saves a chat (not at app start), encrypts the database through
  SQLCipher. An AES-256-GCM key in Android Keystore (the KEK; StrongBox when
  available, else the TEE) wraps it. Only the wrapped DEK is written, as a
  versioned envelope with explicit lengths (`KeyEnvelope`), written
  atomically. The envelope header (database id, KEK alias) is GCM's
  authenticated data, so it cannot be repointed without detection.
- **Raw key, not passphrase.** The DEK is random, so SQLCipher's PBKDF2
  stretching adds nothing. The driver is given the raw-key literal
  `x'<64 hex>'`, which SQLCipher uses directly.
- **Fail closed.** Every failure (envelope missing or malformed, KEK missing
  or invalidated, tag mismatch, wrong key, database id mismatch, schema newer
  than the app, SQLCipher not loaded) is a typed `StorageProblem`. Nothing
  regenerates a key over existing data, deletes files, or opens the database
  without encryption. No destructive Room migration is configured.
- **Hardware keys only, by default.** Where the KEK lives is read from
  KeyInfo at run time. A software-only key is refused (`INSECURE_KEY_STORAGE`)
  instead of silently used.
- **Delete everything is crash-safe.** A reset marker is written first; KEKs
  are destroyed before files; the marker is removed only after checking that
  nothing is left. An interrupted reset finishes before storage opens again.
- **Every pooled connection enforces foreign keys** (cascading deletes) and
  `secure_delete`, set in our own small driver because SQLCipher re-applies its
  defaults (foreign keys off) to each new connection.
- **One Android module.** Room generates platform-specific code and SQLCipher
  is a native Android library, so `:core:storage` is an Android library. Its
  pure parts (envelope, key lifecycle, files) have no Android imports and are
  tested on the JVM; the encrypted path is tested on emulators in CI (API 29,
  and API 35 with 16 KB pages) and on the S24+.
- **No identity vault yet.** Real names are not stored. Step 8b keeps aliases
  stable across re-imports with keyed digests (HMAC with a per-chat secret)
  instead of the names themselves.

## Consequences

- Saved data is encrypted at rest but readable by the app whenever it runs.
  An app lock (authentication-bound key) is a later step; until then the app
  must not claim fingerprint protection.
- If the Keystore key is lost (factory reset, some lock-screen changes on
  some devices), saved chats cannot be recovered: there is no backup by
  design. A user-initiated encrypted export is planned.
- Deleting one chat removes its rows (cascading, `secure_delete` on) but is
  not cryptographic erasure: the shared DEK could still decrypt old fragments
  until "delete everything" destroys it. Per-chat keys would be needed for
  more, and would cost querying and search.
- The APK gains SQLCipher's native library (about 2 MB per CPU type, four types).
- CI gains an emulator job (about 10 minutes per API level).
- No screen saves chats until step 9, after the step 8 tests pass in CI and
  on the S24+.
