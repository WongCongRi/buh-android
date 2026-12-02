// Generates golden fixtures by running the web app's real quickAddParser.ts.
// Run with TZ pinned (CI uses TZ=Asia/Singapore): `bun install && bun test`.
// Output: ../core/logic/build/golden/quickadd.json, read by QuickAddParityTest.kt.
import { setSystemTime, test } from 'bun:test';
import { mkdirSync, writeFileSync } from 'fs';
import { dirname, resolve } from 'path';
import { parseQuickTaskInput, tokenizeQuickTaskInput } from './web-src/utils/quickAddParser';
import inputs from './inputs.json';

const DEFAULT_LISTS = ['Work', 'Projects', 'Personal'];

test('generate quick-add golden fixtures', () => {
  const cases: unknown[] = [];
  for (const now of inputs.nows) {
    // A date-time string without a zone is local time, so TZ decides the instant.
    setSystemTime(new Date(now));
    for (const c of inputs.cases as Array<{ input: string; lists?: string[]; defaultInbox?: boolean; fallback?: string }>) {
      const lists = c.lists ?? DEFAULT_LISTS;
      const parsed = parseQuickTaskInput(c.input, true, Boolean(c.defaultInbox), lists, c.fallback);
      cases.push({
        now,
        input: c.input,
        lists,
        defaultInbox: Boolean(c.defaultInbox),
        fallback: c.fallback ?? null,
        // Reminder ids are random; everything else must match exactly.
        parsed: { ...parsed, reminders: parsed.reminders.map(({ id: _id, ...rest }) => rest) },
        tokens: tokenizeQuickTaskInput(c.input, true, lists),
      });
    }
  }
  setSystemTime();
  const out = resolve(import.meta.dir, process.env.GOLDEN_OUT ?? '../core/logic/build/golden/quickadd.json');
  mkdirSync(dirname(out), { recursive: true });
  writeFileSync(out, JSON.stringify({ tz: process.env.TZ ?? null, cases }, null, 1));
  console.log(`wrote ${cases.length} cases to ${out}`);
});
