// Runs the real handlers and models; only the database calls are replaced. The
// handlers are no longer mounted (see accessControl.test.js).
const assert = require("node:assert/strict");
const test = require("node:test");
const express = require("express");
const { createFile } = require("../controllers/fileController");
const { getSingleUser } = require("../controllers/userController");
const File = require("../models/fileModel");
const User = require("../models/userModel");
const {
  reportForDisplay,
  WITHHELD_REPORT_NOTICE,
} = require("../utils/reportSafety");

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
];

const post = async (path, body) => {
  const app = express();
  app.use(express.json());
  app.post("/user/getUser", getSingleUser);
  app.post("/files/create", createFile);
  const server = app.listen(0, "127.0.0.1");
  await new Promise((resolve) => server.once("listening", resolve));
  try {
    const res = await fetch(`http://127.0.0.1:${server.address().port}${path}`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    });
    return { status: res.status, body: await res.json() };
  } finally {
    server.close();
  }
};

const account = (files = []) =>
  new User({ name: "A", email: "a@example.test", password: "x", files });

test("stimulation advice is withheld and ordinary text is kept", () => {
  for (const text of ADVICE) {
    assert.equal(reportForDisplay(text), WITHHELD_REPORT_NOTICE, text);
  }
  for (const text of [...ORDINARY, "", undefined]) {
    assert.equal(reportForDisplay(text), text);
  }
});

test("/user/getUser hides unsafe saved reports only", async (t) => {
  const unsafe = new File({ path: "a", report: ADVICE[0], predictions: [0, 2] });
  const safe = new File({ path: "b", report: ORDINARY[0], sleepRating: "3.1" });
  const user = account([unsafe, safe]);
  t.mock.method(User, "findById", () => ({ populate: async () => user }));

  const { status, body } = await post("/user/getUser", { userID: "u" });

  assert.equal(status, 200);
  assert.equal(body.user.password, undefined);
  assert.equal(body.user.files[0].report, WITHHELD_REPORT_NOTICE);
  assert.deepEqual(body.user.files[0].predictions, [0, 2]);
  assert.equal(body.user.files[1].report, ORDINARY[0]);
  assert.equal(body.user.files[1].sleepRating, "3.1");
  assert.equal(unsafe.report, ADVICE[0], "the stored record must not change");
  assert.equal(unsafe.toObject().report, ADVICE[0]);
});

test("/files/create stores the original but returns the notice", async (t) => {
  const user = account();
  const stored = [];
  t.mock.method(User, "findById", async () => user);
  t.mock.method(User.prototype, "save", async () => {});
  t.mock.method(File.prototype, "save", async function () {
    stored.push(this.toObject().report);
  });

  const { status, body } = await post("/files/create", {
    userId: "u",
    path: "a",
    report: ADVICE[0],
    predictions: [0, 1, 2, 3, 4],
  });

  assert.equal(status, 201);
  assert.equal(body.file.report, WITHHELD_REPORT_NOTICE);
  assert.deepEqual(body.file.predictions, [0, 1, 2, 3, 4]);
  assert.deepEqual(stored, [ADVICE[0]]);
});
