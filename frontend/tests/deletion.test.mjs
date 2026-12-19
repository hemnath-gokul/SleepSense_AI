import assert from "node:assert/strict";
import test from "node:test";
import { deletionFailure } from "../src/utils/deletion.ts";

test("a 503 says the recording is hidden and where to retry", () => {
  const { title, description } = deletionFailure(503);
  assert.equal(title, "Deletion not finished");
  assert.match(description, /hidden/);
  assert.match(description, /Unfinished deletions/);
});

test("a conflict asks for a manual check instead of another try", () => {
  const { description } = deletionFailure(409);
  assert.match(description, /checked manually/);
  assert.doesNotMatch(description, /try again/i);
});

test("a lost connection does not claim that nothing happened", () => {
  assert.match(deletionFailure(undefined).description, /may have started/);
});

test("other errors stay general", () => {
  assert.equal(deletionFailure(500).title, "Delete failed");
});
