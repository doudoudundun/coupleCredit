"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");

const { ApiError, sendError } = require("../src/errors");
const { withTransaction } = require("../src/utils/transactions");
const { createDiaryRouter } = require("../src/routes/diary");

function createMockRes() {
  const out = { statusCode: 200, body: null };
  return {
    out,
    status(code) {
      out.statusCode = code;
      return this;
    },
    json(payload) {
      out.body = payload;
      return this;
    }
  };
}

test("sendError masks raw MySQL ER_* errors as INTERNAL_ERROR", () => {
  const dbErr = Object.assign(new Error("Unknown column 'foo' in 'field list'"), {
    code: "ER_BAD_FIELD_ERROR",
    errno: 1054
  });
  const res = createMockRes();
  sendError(res, dbErr, "req-123");
  assert.equal(res.out.statusCode, 500);
  assert.deepEqual(res.out.body, {
    ok: false,
    error: {
      code: "INTERNAL_ERROR",
      message: "服务器内部错误",
      requestId: "req-123"
    }
  });
});

test("sendError preserves ApiError code, message, details, and requestId", () => {
  const err = new ApiError(409, "VERSION_CONFLICT", "版本冲突", { currentVersion: 7 });
  const res = createMockRes();
  sendError(res, err, "req-456");
  assert.equal(res.out.statusCode, 409);
  assert.deepEqual(res.out.body, {
    ok: false,
    error: {
      code: "VERSION_CONFLICT",
      message: "版本冲突",
      currentVersion: 7,
      requestId: "req-456"
    }
  });
});

test("withTransaction preserves original error when rollback also fails", async () => {
  let released = false;
  const mockPool = {
    async getConnection() {
      return {
        async beginTransaction() {},
        async commit() {},
        async rollback() {
          throw new Error("connection lost during rollback");
        },
        release() {
          released = true;
        }
      };
    }
  };

  await assert.rejects(
    () => withTransaction(mockPool, async () => {
      throw new ApiError(409, "CONFLICT", "原始业务冲突");
    }),
    (err) => err instanceof ApiError && err.code === "CONFLICT"
  );
  assert.equal(released, true);
});

test("tracked launchd plist template does not embed plaintext DB_PASSWORD, INVITE_CODE, or personal paths", () => {
  const examplePlist = fs.readFileSync(path.join(__dirname, "../launchd/com.couplecredit.api.plist.example"), "utf8");
  assert.doesNotMatch(examplePlist, /<key>DB_PASSWORD<\/key>/);
  assert.doesNotMatch(examplePlist, /<key>INVITE_CODE<\/key>/);
  assert.match(examplePlist, /YOUR_USERNAME/);

  const localPlistPath = path.join(__dirname, "../launchd/com.couplecredit.api.plist");
  if (fs.existsSync(localPlistPath)) {
    const localPlist = fs.readFileSync(localPlistPath, "utf8");
    assert.doesNotMatch(localPlist, /<key>DB_PASSWORD<\/key>/);
    assert.doesNotMatch(localPlist, /<key>INVITE_CODE<\/key>/);
  }
});

test("createDiaryRouter rejects missing JWT secret instead of falling back to hardcoded dev secret", () => {
  const saved = process.env.JWT_SECRET;
  delete process.env.JWT_SECRET;
  try {
    assert.throws(() => createDiaryRouter({ pool: {}, config: {} }), /JWT_SECRET/);
  } finally {
    if (saved !== undefined) process.env.JWT_SECRET = saved;
  }
});
