// The legacy API has no login tokens, so no route may reach a recording.
const assert = require("node:assert/strict");
const test = require("node:test");
const app = require("../app");
const File = require("../models/fileModel");
const User = require("../models/userModel");

const request = async (method, path, body) => {
  const server = app.listen(0, "127.0.0.1");
  await new Promise((resolve) => server.once("listening", resolve));
  try {
    const res = await fetch(`http://127.0.0.1:${server.address().port}${path}`, {
      method,
      headers: { "Content-Type": "application/json" },
      body: body && JSON.stringify(body),
    });
    return { status: res.status, text: await res.text() };
  } finally {
    server.close();
  }
};

test("recording routes are retired and never touch the database", async (t) => {
  const touched = [];
  for (const [model, name] of [
    [User, "findById"],
    [File, "findById"],
    [File, "findByIdAndDelete"],
  ]) {
    t.mock.method(model, name, () => touched.push(name));
  }

  for (const [method, path] of [
    ["POST", "/user/getUser"],
    ["POST", "/USER/getuser/"],
    ["POST", "/files/create"],
    ["POST", "/files/delete"],
    ["POST", "/upload"],
    ["GET", "/uploads/1712345678901.edf"],
  ]) {
    const { status } = await request(method, path, method === "POST" ? { userID: "u", userId: "u", fileId: "f" } : undefined);
    assert.equal(status, 410, `${method} ${path}`);
  }
  assert.deepEqual(touched, []);
});

test("health, registration and login still answer", async () => {
  assert.equal((await request("GET", "/health")).status, 503);
  assert.equal((await request("POST", "/user/register", {})).status, 400);
  assert.equal((await request("POST", "/user/login", {})).status, 400);
});
