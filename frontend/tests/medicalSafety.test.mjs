// Needs Node 22.18 or later, which runs the imported TypeScript directly.
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import {
  reportForDisplay,
  WITHHELD_REPORT_NOTICE,
} from "../src/utils/reportSafety.ts";
import { SLEEP_STAGES } from "../src/utils/sleepStages.ts";

const ADVICE = [
  "Apply 1-1.5 mA during N2.",
  "Use 2mA for ten minutes.",
  "Set it to 0.75 milliamperes.",
  "Consider tDCS before bed.",
  "Electrical stimulation may deepen N3.",
  "Choose a stimulation current of 1.",
  "A current of 1.5 is suitable for REM.",
];
const ORDINARY = [
  "Estimated sleep efficiency: 85.0%.",
  "Your current sleep pattern shows 45.2% N2.",
  "Avoid stimulating activities and caffeine before bed.",
  "EEG records electrical activity of the brain.",
  "REM latency was 90 minutes; N3 made up 18%.",
  "Sleep intensity was highest in the first 2 major cycles.",
];

test("saved reports with stimulation advice are withheld", () => {
  for (const text of ADVICE) {
    assert.equal(reportForDisplay(text), WITHHELD_REPORT_NOTICE, text);
  }
});

test("ordinary and missing reports are unchanged", () => {
  for (const text of [...ORDINARY, "", undefined]) {
    assert.equal(reportForDisplay(text), text);
  }
});

test("stages keep their names and carry no current setting", () => {
  assert.deepEqual(
    SLEEP_STAGES.map((stage) => stage.key),
    ["Wake", "N1", "N2", "N3", "REM"]
  );
  assert.doesNotMatch(JSON.stringify(SLEEP_STAGES), /current|\bmA\b/i);
});

test("no screen mentions a stimulation current", () => {
  const root = fileURLToPath(new URL("../src", import.meta.url));
  for (const name of readdirSync(root, { recursive: true })) {
    if (!/\.tsx?$/.test(name) || name.endsWith("reportSafety.ts")) continue;
    const source = readFileSync(join(root, name), "utf8");
    assert.doesNotMatch(
      source,
      /stimulation|currentRangeMa|currentValue\b|\bmA\b/i,
      name
    );
  }
});
