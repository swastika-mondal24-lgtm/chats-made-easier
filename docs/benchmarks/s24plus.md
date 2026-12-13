# Galaxy S24+ speed test results

The S24+ is the reference test device, not the minimum (docs/phase-0.md).
Method: [ADR 0016](../adr/0016-on-phone-speed-test.md). Debug build installed
from Android Studio (`./gradlew installDebug`), "CME speed test" icon, "Run
with 50,000 messages", phone on charge, other apps closed. Median of 3 runs.

## Run 1 (2026-12-13, before the step 11 merge)

Conditions: Android 14, 10 cores, 256 MB heap limit. **Power saver was on**
and thermal status was "moderate" at the end, so the CPU was throttled; the
import figure is pessimistic. A rerun with power saver off is still needed.

| Stage | Target | Result |
|---|---|---|
| Import and privacy check | 10,000 ms | **27,468 ms: missed** |
| Save | 5,000 ms | 3,070 ms: OK |
| Open saved chat (first 500) | 300 ms | 16 ms: OK |
| Newer export: import | (none) | 27,782 ms |
| Newer export: save new only | (none) | 1,163 ms |
| Delete chat | (none) | 2,457 ms |
| Peak Java heap | 256 MB | 118 MB: OK |
| Peak native heap | (none) | 100 MB |

Flagged and left out: 0. Added by the newer export: 1,000 (all of them, correct).

### What the miss means

The target stays at 10 s (ADR 0016: fix the slow stage, do not move the
target). Optimisation was deferred by the owner on 2026-12-13 to finish
Phase 2 first; it is tracked as Phase 1 debt in [phase-1.md](../phase-1.md).

Profile of the same import on a desktop JVM (50,000 synthetic messages,
about 3.1 s there; the phone was about 9x slower with power saver on):

| Part | Share |
|---|---|
| Parser passes (format, senders, records) | about 30 % |
| Masking each message (PrivacySession: rules, names) | about 36 % |
| Residual scan of the whole masked chat | about 29 % |

One clear defect was fixed at once: the residual scan searched every message
once per known phone number and email (1,250 + 500 values, so about 90 million
searches). It now looks each position up in an index (same matches; all
privacy-verify, ingestion and privacy tests pass): 3.1 s to 2.5 s on the
desktop. The rest needs real work for later: masking and scanning on
several cores (the S24+ has 10), and fewer parser passes.

### Raw report

```
Chats Made Easier speed test (step 10), debug build
Device: samsung SM-S926B, Android 14 (API 34)
Cores: 10, heap limit: 256 MB
Thermal status at end: moderate, power saver: true
Messages: 50,000 (+1,000 in the newer export), runs: 3, median shown
Import and privacy check        27,468 ms MISSED (target 10000)   runs: [26842, 27468, 28542]
Save                             3,070 ms OK (target 5000)   runs: [2719, 3300, 3070]
Open saved chat (first 500)         16 ms OK (target 300)   runs: [15, 32, 16]
Newer export: import            27,782 ms   runs: [27303, 35953, 27782]
Newer export: save new only      1,163 ms   runs: [1132, 1333, 1163]
Delete chat                      2,457 ms   runs: [2457, 2725, 2411]
Peak Java heap: 118 MB OK (target 256)
Peak native heap: 100 MB
Flagged and left out: 0; added by newer export: 1000
```
