# Parity fixtures

`web-src/` is a copy of the files from the buh. web app (`src/`) that
`quickAddParser.ts` depends on. `quickAddParser.ts` carries the Android-only fixes, each marked
"Android fix" (strip by match position, bare "high"/"low" only as the last word, "29 Feb" finds
the next leap year); keep them when copying in a newer web version. CI runs them with Bun to generate golden fixtures, and
`core/logic/src/test/.../QuickAddParityTest.kt` checks that the Kotlin port gives the same
result for every input in `inputs.json` at every clock time in `nows` (TZ=Asia/Singapore).

When the web parser changes, copy the updated files into `web-src/` and push. CI then
reports every case where Kotlin differs.

Run locally (needs Bun):

```
cd parity
bun install
TZ=Asia/Singapore bun test
cd ..
gradle :core:logic:test
```

Without the fixture file, the parity test is skipped (the hand-written tests still run).
