// Real media HTTP route + disposable files + relational pool fixture. No mysql/config/.env is loaded.
// Unlike pre-authorized row mocks, the fixture resolves whichever relationship source the SQL reads.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const express = require('express');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { createMediaRouter } = require('../src/routes/media');
const { signMediaRef } = require('../src/utils/mediaRef');
const { sendError } = require('../src/errors');

const SECRET = 'isolated-media-acl-test-secret-0123456789';
const BYTES = Buffer.from('isolated media ACL fixture bytes\n');

async function fixture(t) {
  const uploadsRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'media-canonical-acl-'));
  fs.writeFileSync(path.join(uploadsRoot, 'image.jpg'), BYTES);
  const state = {
    users: new Map([
      [137, { relationship_id: null }], [138, { relationship_id: null }],
      [139, { relationship_id: 43 }], // stale mirror left from an old relationship
      [199, { relationship_id: 44 }]  // stale/incorrect mirror must never confer membership
    ]),
    relationships: [
      { relationship_id: 44, user_id_1: 137, user_id_2: 138, status: 'active' },
      { relationship_id: 43, user_id_1: 137, user_id_2: 139, status: 'dissolved' }
    ],
    rows: [
      { id: 11, userId: 137, relationshipId: 44 },
      { id: 12, userId: 137, relationshipId: null },
      { id: 13, userId: 137, relationshipId: 43 }
    ]
  };
  const calls = [];
  const pool = {
    async execute(sql, params) {
      calls.push({ sql, params });
      assert.match(sql, /^\s*SELECT\b/i, 'fixture must never execute a business-data write');
      assert.match(sql, /FROM (?:inventory|bills) t\b/);
      const record = state.rows.find(row => row.id === Number(params.at(-1)));
      if (!record) return [[]];
      let viewerRelationshipId = null;
      if (/LEFT JOIN users u\b/.test(sql)) {
        // Faithful old-schema behavior: a normal bind leaves this users column NULL.
        viewerRelationshipId = state.users.get(Number(params[0]))?.relationship_id ?? null;
      } else {
        assert.match(sql, /LEFT JOIN couple_relationships r\b/);
        assert.match(sql, /r\.relationship_id\s*=\s*t\.relationship_id/);
        assert.match(sql, /r\.status\s*=\s*'active'/);
        assert.match(sql, /r\.user_id_1\s*=\s*\?\s+OR\s+r\.user_id_2\s*=\s*\?/);
        assert.equal(params.length, 3, 'bind both membership placeholders and the requested record ID');
        assert.equal(Number(params[0]), Number(params[1]));
        const viewer = Number(params[0]);
        const relationship = state.relationships.find(rel =>
          rel.relationship_id === record.relationshipId && rel.status === 'active'
          && (rel.user_id_1 === viewer || rel.user_id_2 === viewer));
        viewerRelationshipId = relationship?.relationship_id ?? null;
      }
      return [[{ ...record, images: JSON.stringify(['/uploads/image.jpg']), viewerRelationshipId }]];
    }
  };
  const app = express();
  app.use('/api/media', createMediaRouter({
    pool, config: { jwtSecret: SECRET }, uploadsRoot,
    resolveViewer: async req => {
      const match = /^Bearer fixture-(\d+)$/.exec(req.headers.authorization || '');
      const viewer = match && Number(match[1]);
      return state.users.has(viewer) ? viewer : null;
    }
  }));
  app.use((error, _req, res, _next) => sendError(res, error));
  const server = app.listen(0, '127.0.0.1');
  await new Promise(resolve => server.once('listening', resolve));
  t.after(async () => {
    await new Promise(resolve => server.close(resolve));
    fs.rmSync(uploadsRoot, { recursive: true, force: true });
  });
  const base = 'http://127.0.0.1:' + server.address().port;
  function signedUrl(module, id, viewer, kind = 'photos') {
    return `/api/media/${module}/${id}/${kind}/0?st=`
      + signMediaRef({ secret: SECRET, module, id, viewerId: viewer });
  }
  async function get(module, id, viewer, mode, kind = 'photos') {
    const url = mode === 'signed' ? signedUrl(module, id, viewer, kind) : `/api/media/${module}/${id}/${kind}/0`;
    const response = await fetch(base + url, {
      headers: mode === 'bearer' ? { Authorization: `Bearer fixture-${viewer}` } : {}
    });
    return { status: response.status, headers: response.headers, bytes: Buffer.from(await response.arrayBuffer()) };
  }
  return { state, calls, get, signedUrl, fetchUrl: url => fetch(base + url) };
}

test('normal bind with NULL users.relationship_id: both members read shared bill/inventory photos and receipts', async t => {
  const h = await fixture(t);
  for (const module of ['inventory', 'bills']) for (const kind of ['photos', 'receipts']) {
    for (const viewer of [137, 138]) for (const mode of ['signed', 'bearer']) {
      const response = await h.get(module, 11, viewer, mode, kind);
      assert.equal(response.status, 200, `${module}/${kind}: ${mode} member ${viewer}`);
      assert.deepEqual(response.bytes, BYTES);
      assert.match(response.headers.get('cache-control'), /private/);
    }
  }
});

test('a nonmember with a misleading legacy relationship field still receives uniform 404', async t => {
  const h = await fixture(t);
  for (const module of ['inventory', 'bills']) for (const mode of ['signed', 'bearer']) {
    const response = await h.get(module, 11, 199, mode);
    assert.equal(response.status, 404, `${module}: ${mode} stale users mirror must not grant access`);
    assert.equal(JSON.parse(response.bytes).error.code, 'MEDIA_NOT_FOUND');
  }
});

test('private records remain owner-only while coupled; current partner and strangers cannot read them', async t => {
  const h = await fixture(t);
  for (const module of ['inventory', 'bills']) for (const mode of ['signed', 'bearer']) {
    assert.deepEqual((await h.get(module, 12, 137, mode)).bytes, BYTES);
    for (const viewer of [138, 139, 199]) {
      assert.equal((await h.get(module, 12, viewer, mode)).status, 404);
    }
  }
});

test('old dissolved relationship records cannot be read by their creator or former partner', async t => {
  const h = await fixture(t);
  for (const module of ['inventory', 'bills']) for (const mode of ['signed', 'bearer']) {
    for (const viewer of [137, 138, 139]) {
      assert.equal((await h.get(module, 13, viewer, mode)).status, 404, `${module}: old relationship ${viewer}`);
    }
  }
});

test('ACL is reread on every request: unbind revokes still-valid signatures and Bearer access immediately', async t => {
  const h = await fixture(t);
  for (const module of ['inventory', 'bills']) {
    const signed = h.signedUrl(module, 11, 138);
    const before = await h.fetchUrl(signed);
    await before.arrayBuffer();
    assert.equal(before.status, 200);
    h.state.relationships[0].status = 'dissolved';
    // New relationship membership must not confer access to the old relationship's records.
    h.state.relationships.push({ relationship_id: 45, user_id_1: 137, user_id_2: 199, status: 'active' });
    const oldSignature = await h.fetchUrl(signed);
    await oldSignature.arrayBuffer();
    assert.equal(oldSignature.status, 404, 'unexpired signature does not replace live membership');
    for (const viewer of [137, 138, 199]) {
      assert.equal((await h.get(module, 11, viewer, 'bearer')).status, 404);
    }
    h.state.relationships[0].status = 'active';
    h.state.relationships.pop();
  }
  assert.equal(h.calls.length, 10, 'each content read must perform a fresh ACL query');
});

test('missing authentication is rejected before querying either relationship source', async t => {
  const h = await fixture(t);
  const response = await h.fetchUrl('/api/media/inventory/11/photos/0');
  const body = await response.json();
  assert.equal(response.status, 401);
  assert.equal(body.error.code, 'UNAUTHORIZED');
  assert.equal(h.calls.length, 0);
});
