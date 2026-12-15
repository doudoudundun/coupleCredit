// 账单 / 物资图片受保护通道（M-4）测试
//
// 这套东西的价值全在「越权拿不到」这一条上：签名算错、ACL 写松、下标越界任意一条漏了，
// 结果就是「看起来加了鉴权，实际谁都能看」。所以除了签名本身，必须把
// 「换个人 / 换个 id / 换张下标 / 换种地址」这四类越权都测出来。
const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");

const mediaRef = require("../src/utils/mediaRef");
const { createMediaRouter } = require("../src/routes/media");

const SECRET = "test-secret-for-media-ref-0123456789";

function token(params) {
  return mediaRef.signMediaRef({ secret: SECRET, ...params });
}

// ---------- 签名本身 ----------

test("签名：模块 + id + 查看者绑定，换任意一项都验不过", () => {
  const st = token({ module: "bills", id: 12, viewerId: 7 });
  assert.deepEqual(mediaRef.verifyMediaRef({ secret: SECRET, module: "bills", id: 12, token: st }), { viewerId: 7 });
  assert.equal(mediaRef.verifyMediaRef({ secret: SECRET, module: "bills", id: 13, token: st }), null, "换 id 必须失效");
  assert.equal(mediaRef.verifyMediaRef({ secret: SECRET, module: "inventory", id: 12, token: st }), null, "换模块必须失效");
  assert.equal(mediaRef.verifyMediaRef({ secret: "another-secret", module: "bills", id: 12, token: st }), null,
    "换密钥必须失效（否则泄一个 secret 就全库可见）");
  assert.equal(mediaRef.verifyMediaRef({ secret: SECRET, module: "bills", id: 12, token: st + "x" }), null, "被改过的串必须失效");
  assert.equal(mediaRef.verifyMediaRef({ secret: SECRET, module: "bills", id: 12, token: "" }), null);
  assert.equal(mediaRef.verifyMediaRef({ secret: SECRET, module: "bills", id: 12, token: "not-base64url!!" }), null,
    "垃圾输入不能抛异常，只能返回 null");
  assert.equal(mediaRef.verifyMediaRef({ secret: SECRET, module: "unknown", id: 12, token: st }), null, "模块白名单之外一律拒绝");
});

test("签名：过期不再接受，且拒绝「未来过远」的 exp", async () => {
  const st = token({ module: "bills", id: 1, viewerId: 2, ttlMs: 1 });
  await new Promise((resolve) => setTimeout(resolve, 10));
  assert.equal(mediaRef.verifyMediaRef({ secret: SECRET, module: "bills", id: 1, token: st }), null, "过期必须失效");

  // 伪造一个 exp 在很远的将来、签名却按真实规则算的串（模拟「自己延长有效期」）
  const crypto = require("crypto");
  const exp = Date.now() + mediaRef.DEFAULT_TTL_MS * 10;
  const sig = crypto.createHmac("sha256", SECRET).update(`bills.1.${exp}.2`).digest("base64url");
  const forged = Buffer.from(`${exp}.2.${sig}`).toString("base64url");
  assert.equal(mediaRef.verifyMediaRef({ secret: SECRET, module: "bills", id: 1, token: forged }), null,
    "超过上限的有效期必须拒绝，否则签名等于永不过期");
});

test("地址构造：/uploads 换成受保护地址，外链原样保留，没有查看者就不给", () => {
  const url = mediaRef.buildMediaUrl({ secret: SECRET, module: "bills", id: 12, kind: "photos", index: 0, viewerId: 7 });
  assert.ok(url.startsWith("/api/media/bills/12/photos/0?st="), url);
  assert.throws(() => mediaRef.buildMediaUrl({ secret: SECRET, module: "bills", id: 1, kind: "nope", index: 0, viewerId: 7 }),
    /MEDIA_KIND_UNSUPPORTED/);

  const mixed = mediaRef.signImageList({
    secret: SECRET, module: "inventory", id: 3, kind: "photos",
    list: ["/uploads/a.jpg", "https://cdn.example.com/b.jpg", ""],
    viewerId: 9
  });
  assert.equal(mixed.length, 3, "长度必须与入参一致，客户端按下标对齐");
  assert.ok(mixed[0].startsWith("/api/media/inventory/3/photos/0?st="));
  assert.equal(mixed[1], "https://cdn.example.com/b.jpg", "第三方图片服务端代理不了，原样返回");
  assert.equal(mixed[2], "");

  assert.deepEqual(mediaRef.signImageList({ secret: SECRET, module: "bills", id: 1, kind: "photos", list: [], viewerId: 9 }), []);
  assert.deepEqual(mediaRef.signImageList({ secret: SECRET, module: "bills", id: 1, kind: "photos", list: ["/uploads/a.jpg"], viewerId: null }), [],
    "没有查看者时宁可不给地址");
});

test("响应字段：缺 secret / 查看者 / id 时不返回半成品字段", () => {
  const full = mediaRef.signedMediaFields({
    secret: SECRET, module: "bills", id: 5, photos: ["/uploads/a.jpg"], receipts: [], viewerId: 3
  });
  assert.equal(full.photoMedia.length, 1);
  assert.deepEqual(full.receiptMedia, []);
  assert.deepEqual(mediaRef.signedMediaFields({ secret: "", module: "bills", id: 5, photos: [], receipts: [], viewerId: 3 }), {});
  assert.deepEqual(mediaRef.signedMediaFields({ secret: SECRET, module: "bills", id: 5, photos: [], receipts: [], viewerId: null }), {});
  assert.deepEqual(mediaRef.signedMediaFields({ secret: SECRET, module: "bills", id: null, photos: [], receipts: [], viewerId: 3 }), {});
});

test("磁盘路径：只认 /uploads 下的文件，挡目录穿越", () => {
  const root = "/srv/app/uploads";
  assert.equal(mediaRef.uploadedAbsolutePath(root, "/uploads/a.jpg"), path.resolve(root, "a.jpg"));
  assert.equal(mediaRef.uploadedAbsolutePath(root, "/uploads/sub/a.jpg"), path.resolve(root, "sub/a.jpg"));
  assert.equal(mediaRef.uploadedAbsolutePath(root, "/uploads/../etc/passwd"), null, "穿越必须挡住");
  assert.equal(mediaRef.uploadedAbsolutePath(root, "/uploads/../../etc/passwd"), null);
  assert.equal(mediaRef.uploadedAbsolutePath(root, "https://evil.example.com/a.jpg"), null, "外链不走本地文件");
  assert.equal(mediaRef.uploadedAbsolutePath(root, "/uploadsX/a.jpg"), null);
  assert.equal(mediaRef.uploadedAbsolutePath(root, null), null);
});

// ---------- 端点 ----------

const UPLOADS = fs.mkdtempSync(path.join(os.tmpdir(), "media-"));
fs.writeFileSync(path.join(UPLOADS, "a.jpg"), "fake-jpeg-bytes");

function poolWith(rows) {
  const calls = [];
  return {
    calls,
    execute: async (sql, params) => {
      calls.push({ sql, params });
      return [rows(params)];
    }
  };
}

function invoke(router, { module, id, kind, index, st, bearer }) {
  const layer = router.stack.find((l) => l.route && l.route.path === "/:module/:id/:kind/:index");
  assert.ok(layer, "路由未注册");
  const handler = layer.route.stack[0].handle;
  const req = {
    params: { module, id: String(id), kind, index: String(index) },
    query: st === undefined ? {} : { st },
    headers: bearer ? { authorization: `Bearer ${bearer}` } : {}
  };
  return new Promise((resolve) => {
    let settled = false;
    const finish = (value) => { if (!settled) { settled = true; resolve(value); } };
    const res = {
      statusCode: 200,
      headersSent: false,
      headers: {},
      set(k, v) { this.headers[k] = v; return this; },
      type(v) { this.headers["Content-Type"] = v; return this; },
      sendFile(p, cb) { this.sentPath = p; if (cb) cb(null); finish({ status: this.statusCode, res: this }); },
      status(code) { this.statusCode = code; return this; },
      json(body) { finish({ status: this.statusCode, body }); }
    };
    handler(req, res, (err) => finish({ error: err }));
  });
}

const ACCOUNT = { jwtSecret: SECRET };

test("端点：本人私人账单可读，别人拿同一签名读不到", async () => {
  const owner = poolWith((params) => ([{
    id: 12, userId: Number(params[0]) === 7 ? 7 : 99, relationshipId: null,
    images: JSON.stringify(["/uploads/a.jpg"]), viewerRelationshipId: null
  }]));
  const router = createMediaRouter({ pool: owner, config: ACCOUNT, uploadsRoot: UPLOADS });

  const ok = await invoke(router, { module: "bills", id: 12, kind: "photos", index: 0, st: token({ module: "bills", id: 12, viewerId: 7 }) });
  assert.equal(ok.status, 200);
  assert.equal(ok.res.sentPath, path.join(UPLOADS, "a.jpg"));
  assert.match(String(ok.res.headers["Cache-Control"]), /private/, "图片不能被公共缓存");
  assert.equal(ok.res.headers["Content-Type"], "image/jpeg");

  // 同一张账单，签名是给 user 8 的（不是所有者）→ 404
  const other = await invoke(router, { module: "bills", id: 12, kind: "photos", index: 0, st: token({ module: "bills", id: 12, viewerId: 8 }) });
  assert.equal(other.error.status, 404, "非所有者必须拿不到（用 404 不暴露存在性）");
});

test("端点：关系账单同关系成员可读，解绑后的成员读不到", async () => {
  const pool = poolWith((params) => ([{
    id: 3, userId: 1, relationshipId: 55,
    images: JSON.stringify(["/uploads/a.jpg"]),
    viewerRelationshipId: Number(params[0]) === 2 ? 55 : null // user2 在同关系，user9 已解绑
  }]));
  const router = createMediaRouter({ pool, config: ACCOUNT, uploadsRoot: UPLOADS });

  const member = await invoke(router, { module: "bills", id: 3, kind: "photos", index: 0, st: token({ module: "bills", id: 3, viewerId: 2 }) });
  assert.equal(member.status, 200);

  const gone = await invoke(router, { module: "bills", id: 3, kind: "photos", index: 0, st: token({ module: "bills", id: 3, viewerId: 9 }) });
  assert.equal(gone.error.status, 404, "解绑后用旧链接必须失效（ACL 每次读都复核）");
});

test("端点：无签名无会话 401；下标越界/外链/缺文件一律 404", async () => {
  const rows = (params) => ([{
    id: 5, userId: Number(params[0]), relationshipId: null,
    images: JSON.stringify(["/uploads/a.jpg", "https://cdn.example.com/x.jpg", "/uploads/missing.jpg"]),
    viewerRelationshipId: null
  }]);
  const router = createMediaRouter({ pool: poolWith(rows), config: ACCOUNT, uploadsRoot: UPLOADS });
  const good = token({ module: "bills", id: 5, viewerId: 4 });

  const anon = await invoke(router, { module: "bills", id: 5, kind: "photos", index: 0 });
  assert.equal(anon.error.status, 401);

  const outOfRange = await invoke(router, { module: "bills", id: 5, kind: "photos", index: 9, st: good });
  assert.equal(outOfRange.error.status, 404, "下标超出库里的数组范围要拒绝");

  const external = await invoke(router, { module: "bills", id: 5, kind: "photos", index: 1, st: good });
  assert.equal(external.error.status, 404, "外链不本地代理");

  const missing = await invoke(router, { module: "bills", id: 5, kind: "photos", index: 2, st: good });
  assert.equal(missing.error.status, 404, "磁盘上没有的文件不能报 200");

  const badModule = await invoke(router, { module: "orders", id: 5, kind: "photos", index: 0, st: good });
  assert.equal(badModule.error.status, 404);

  const badKind = await invoke(router, { module: "bills", id: 5, kind: "avatar", index: 0, st: good });
  assert.equal(badKind.error.status, 404);
});

test("端点：签名无效但 Bearer 会话有效时放行（给能加请求头的客户端）", async () => {
  const pool = poolWith((params) => ([{
    id: 8, userId: Number(params[0]), relationshipId: null,
    images: JSON.stringify(["/uploads/a.jpg"]), viewerRelationshipId: null
  }]));
  const router = createMediaRouter({
    pool, config: ACCOUNT, uploadsRoot: UPLOADS,
    resolveViewer: async (req) => (req.headers.authorization === "Bearer good-token" ? 6 : null)
  });

  const viaBearer = await invoke(router, { module: "bills", id: 8, kind: "photos", index: 0, bearer: "good-token" });
  assert.equal(viaBearer.status, 200);

  const badBearer = await invoke(router, { module: "bills", id: 8, kind: "photos", index: 0, bearer: "expired" });
  assert.equal(badBearer.error.status, 401);
});

test("接线：index.js 在全局鉴权之前挂 /api/media，且 /uploads 受 PUBLIC_UPLOADS 控制", () => {
  const src = fs.readFileSync(path.join(__dirname, "../src/index.js"), "utf8");
  const mediaMount = src.indexOf('app.use("/api/media"');
  const authMount = src.indexOf("app.use(authMiddleware)");
  assert.ok(mediaMount > 0, "未挂载 /api/media");
  assert.ok(authMount > mediaMount, "/api/media 必须在全局鉴权之前（它自带签名鉴权）");
  assert.ok(/if \(config\.publicUploads\) \{/.test(src), "/uploads 静态通道要能被关闭");
  assert.ok(/PUBLIC_UPLOADS/.test(fs.readFileSync(path.join(__dirname, "../src/config.js"), "utf8")),
    "配置项必须存在，否则开关是假的");
  // 账单 / 物资路由必须拿到 config（签名要 jwtSecret）
  assert.ok(/createBillsRouter\(\{ pool, config \}\)/.test(src));
  assert.ok(/createInventoryRouter\(\{ pool, config \}\)/.test(src));
});
