# 0011. Check masked text with a second scanner that uses different methods

- Status: Accepted
- Date: 2026-12-11

## Context

The masking engine (ADR 0010) is pattern- and dictionary-based. Whatever it
misses goes into storage and, later, to a model. A second check is cheap
insurance, but only if it misses different things. The step 6 review pointed
out that our first design claimed separate code means separate blind spots.
It does not: two regex scanners that both look for digit-shaped phone numbers
both miss "nine eight seven six...".

## Options considered

1. **Run the step 5 engine a second time with stricter settings.** Easy, but
   it shares every blind spot by construction.
2. **A separate module with the same kinds of rules.** Catches bugs in the
   first engine's code, not gaps in its approach.
3. **A separate module that uses complementary methods** where step 5 is
   weak, and is fed the engine's knowledge only through narrow interfaces.
   More code, but each method targets a known gap.
4. **On-device NER.** Would find unknown names, but needs a model, a
   dependency and evaluation data we do not have yet.

## Decision

Option 3. `:core:privacy-verify` depends only on `:core:model`; Gradle stops
it importing `:core:privacy`. Its methods are chosen to differ from step 5:

| Step 5 does | Step 6 adds |
| --- | --- |
| Digit patterns per identifier type | Digit runs scored by length, shape and nearby words; look-alike letters (o for 0) inside runs; numbers spelt out in English, Hinglish and romanised Bengali |
| One message at a time | Values split across up to 5 consecutive messages from one sender; a short code answering "otp?" |
| Names of participants, capitalised | Known names in lower case, with stretched letters ("Rahuuul"), Indic suffixes; unknown names after honorifics ("Mr Banerjee", "Rumpa di") |
| Masks every URL | Looks inside missed links: credentials, secret-named parameters, payment and WhatsApp links, share links, map coordinates, shorteners |
| Case-sensitive PAN, plain emails | Lower-case PAN, "name at gmail dot com", high-entropy tokens, vendor key prefixes |
| Its own folding of digits and invisible characters | A separate normaliser that drops every Unicode FORMAT character by category |

The engine's knowledge reaches the scanner only as `KnownValues` (values in,
nothing out but counts and matches) and `AliasSpan` (where each alias was
put). Alias-shaped text without an `AliasSpan` is not trusted.

Results are a sealed `ScanResult` (Passed, ReviewRequired, Blocked, Failed,
Cancelled). Findings carry category, severity, position, confidence, reason
and a recommended action, never the matched text. A `ResidualRiskPolicy`
maps severities to decisions: `IMPORT` blocks CRITICAL and reviews MEDIUM and
HIGH; `OUTBOUND`, for the Phase 3 cloud gateway, blocks HIGH and reviews LOW.

## Consequences

- Measured on a synthetic evasion corpus, the engine alone masks 53% of
  planted values; with the scanner, 100% are masked or flagged. The corpus
  was written by the same author as both scanners, so this shows the methods
  work as designed, not real-world recall.
- The scanner only reports. Masking a finding is the review screen's job
  (step 9), followed by a fresh scan; there is no automatic remediation.
- Known false alarms: phone-shaped 10-digit PNRs, long commit hashes, and
  fictional names after honorifics. Step 9 must let the person dismiss them.
- Deferred, with reasons in DEVELOPERS_GUIDE section 11: the outbound
  gateway and payload hashing (no network until Phase 3), immutable verified
  payloads (step 7/8), NER, deep URL decoding, Aho-Corasick (not needed at
  current speed).
