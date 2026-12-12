import assert from "node:assert/strict";
import test from "node:test";
import { downloadErrorMessage, saveBlob } from "../src/utils/download.ts";

const fakeBrowser = (t, click) => {
  const live = new Set();
  const links = [];
  t.mock.timers.enable({ apis: ["setTimeout"] });
  t.mock.method(URL, "createObjectURL", () => {
    live.add("blob:1");
    return "blob:1";
  });
  t.mock.method(URL, "revokeObjectURL", (url) => live.delete(url));
  globalThis.document = {
    createElement: () => {
      const link = { click, remove: () => (link.removed = true) };
      links.push(link);
      return link;
    },
    body: { appendChild: () => {} },
  };
  t.after(() => delete globalThis.document);
  return { live, links };
};

test("a download is named, saved and released", (t) => {
  const clicked = [];
  const { live, links } = fakeBrowser(t, function () {
    clicked.push([this.href, this.download, live.size]);
  });

  saveBlob(new Blob(["eeg"]), "night.edf");

  assert.deepEqual(clicked, [["blob:1", "night.edf", 1]]);
  assert.equal(links[0].removed, true);
  t.mock.timers.tick(1000);
  assert.equal(live.size, 0);
});

test("the object URL is released even when saving fails", (t) => {
  const { live, links } = fakeBrowser(t, () => {
    throw new Error("blocked");
  });

  assert.throws(() => saveBlob(new Blob(["eeg"]), "night.edf"), /blocked/);

  t.mock.timers.tick(1000);
  assert.equal(links[0].removed, true);
  assert.equal(live.size, 0);
});

test("each failure gets a useful message", () => {
  const messages = [401, 404, 500, undefined].map(downloadErrorMessage);
  assert.match(messages[0], /sign in/);
  assert.match(messages[1], /no longer available/);
  assert.match(messages[2], /try again/);
  assert.match(messages[3], /reach the server/);
  assert.equal(new Set(messages).size, 4);
});
