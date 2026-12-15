// Real inventory routes + real transactional idempotency wrapper, with an isolated SQL fixture.
// No mysql driver, application config or business database connection is used.
const test = require('node:test');
const assert = require('node:assert/strict');
const { createInventoryRouter } = require('../src/routes/inventory');

function fixture() {
  let state = { items: [
    { id: 1, userId: 1, relationshipId: null, quantity: 10 },
    { id: 2, userId: 1, relationshipId: 9, quantity: 10 }
  ], receipts: {}, mutations: 0 };
  const relationships = [{ relationship_id: 9, user_id_1: 1, user_id_2: 2, status: 'active' }];
  let queue = Promise.resolve(), failReceipt = false, failCommit = false;
  const clone = value => JSON.parse(JSON.stringify(value));
  function execute(db, sql, args) {
    if (/INSERT INTO idempotency_records/.test(sql)) {
      const key = args.slice(0, 3).join('|');
      if (db.receipts[key]) throw Object.assign(new Error('duplicate'), { code: 'ER_DUP_ENTRY' });
      db.receipts[key] = { request_hash: args[3], status: 'processing' };
      return [{ affectedRows: 1 }];
    }
    if (/UPDATE idempotency_records/.test(sql)) {
      if (failReceipt) { failReceipt = false; throw new Error('receipt write lost'); }
      Object.assign(db.receipts[args.slice(1).join('|')], { response_json: args[0], status: 'completed' });
      return [{ affectedRows: 1 }];
    }
    if (/FROM idempotency_records/.test(sql)) return [[db.receipts[args.join('|')]].filter(Boolean)];
    if (/FROM couple_relationships/.test(sql)) {
      const exact = /relationship_id = \?/.test(sql);
      const rel = relationships.find(row => row.status === 'active'
        && (!exact || row.relationship_id === args[0])
        && [row.user_id_1, row.user_id_2].includes(args[exact ? 1 : 0]));
      return [[rel].filter(Boolean)];
    }
    if (/^SELECT .* FROM inventory/.test(sql)) {
      let item = db.items.find(row => row.id === args[0]);
      if (/AND \(relationship_id/.test(sql)) item = item && (item.relationshipId === args[1] || item.relationshipId == null && item.userId === args[2]) ? item : null;
      else if (/AND user_id/.test(sql)) item = item && item.userId === args[1] && item.relationshipId == null ? item : null;
      return [[item && { ...item }].filter(Boolean)];
    }
    if (/UPDATE inventory SET quantity/.test(sql)) {
      const item = db.items.find(row => row.id === args[1]);
      if (!item || /quantity -/.test(sql) && item.quantity < args[0]) return [{ affectedRows: 0 }];
      item.quantity += /quantity -/.test(sql) ? -args[0] : args[0];
      db.mutations++;
      return [{ affectedRows: 1 }];
    }
    throw new Error('Unexpected SQL: ' + sql);
  }
  const pool = {
    execute: async (sql, args) => execute(state, sql, args),
    getConnection: async () => {
      let local, unlock, active = false;
      return {
        async beginTransaction() {
          const previous = queue;
          queue = new Promise(resolve => { unlock = resolve; });
          await previous;
          local = clone(state); active = true;
        },
        execute: async (sql, args) => execute(local, sql, args),
        async commit() {
          if (failCommit) { failCommit = false; throw new Error('commit rejected'); }
          state = local; active = false; unlock();
        },
        async rollback() { if (active) { active = false; unlock(); } },
        release() {}
      };
    }
  };
  const router = createInventoryRouter({ pool, config: {} });
  function post(kind, body, id = 1, userId = 1) {
    const handler = router.stack.find(layer => layer.route?.path === '/:id/' + kind).route.stack[0].handle;
    return new Promise(resolve => handler({ params: { id: String(id) }, userId, body }, {
      json: value => resolve({ status: 200, body: value })
    }, error => resolve({ status: error.status || 500, error })));
  }
  return { post, relationships, state: () => state,
    failReceipt: () => { failReceipt = true; }, failCommit: () => { failCommit = true; } };
}
const payload = (kind, amount = 2, key = 'inventory-key-1', relationshipId = null) => ({
  [kind === 'consume' ? 'consumeAmount' : 'addAmount']: amount,
  idempotencyKey: key, expectedRelationshipId: relationshipId
});

for (const kind of ['consume', 'replenish']) {
  test(`${kind}: lost-response replay and parallel repeated clicks change stock once and return the original receipt`, async () => {
    const h = fixture();
    const first = await h.post(kind, payload(kind)); // caller deliberately discards this successful response
    const retries = await Promise.all(Array.from({ length: 8 }, () => h.post(kind, payload(kind))));
    assert.equal(first.status, 200);
    retries.forEach(result => assert.deepEqual(result, first));
    assert.equal(h.state().items[0].quantity, kind === 'consume' ? 8 : 12);
    assert.equal(h.state().mutations, 1);
    assert.equal(Object.values(h.state().receipts).filter(row => row.status === 'completed').length, 1);
  });
}

test('one key freezes operation, quantity, record ID and expected ownership; conflicts never execute', async () => {
  const h = fixture();
  await h.post('consume', payload('consume'));
  for (const result of [
    await h.post('consume', payload('consume', 3)),
    await h.post('replenish', payload('replenish')),
    await h.post('consume', payload('consume'), 2),
    await h.post('consume', payload('consume', 2, 'inventory-key-1', 9))
  ]) { assert.equal(result.status, 409); assert.equal(result.error.code, 'IDEMPOTENCY_CONFLICT'); }
  assert.equal(h.state().mutations, 1);
});

test('receipt-write/commit failures roll back stock and the key together; retry remains safe', async () => {
  for (const fault of ['failReceipt', 'failCommit']) {
    const h = fixture(); h[fault]();
    assert.equal((await h.post('consume', payload('consume'))).status, 500);
    assert.equal(h.state().items[0].quantity, 10);
    assert.equal(Object.keys(h.state().receipts).length, 0);
    assert.equal((await h.post('consume', payload('consume'))).status, 200);
    assert.equal(h.state().items[0].quantity, 8);
  }
});

test('definite insufficient-stock failure leaves no receipt; a new intent can succeed', async () => {
  const h = fixture();
  assert.equal((await h.post('consume', payload('consume', 11))).error.code, 'INSUFFICIENT_STOCK');
  assert.equal(Object.keys(h.state().receipts).length, 0);
  assert.equal((await h.post('consume', payload('consume', 2, 'inventory-new-key'))).status, 200);
  assert.equal(h.state().items[0].quantity, 8);
});

test('keyed adjustments recheck canonical membership and exact record ownership inside the transaction', async () => {
  const h = fixture();
  assert.equal((await h.post('consume', payload('consume', 2, 'member-key-1', 9), 2, 2)).status, 200);
  assert.equal((await h.post('consume', payload('consume', 2, 'stranger-key', 9), 2, 3)).status, 404);
  assert.equal((await h.post('consume', payload('consume', 2, 'stranger-wrong-scope'), 2, 3)).status, 404);
  assert.equal((await h.post('consume', payload('consume', 2, 'private-key'), 1, 2)).status, 404);
  assert.equal((await h.post('consume', payload('consume', 2, 'wrong-scope'), 2, 1)).error.code, 'RELATIONSHIP_CHANGED');
  h.relationships[0].status = 'dissolved';
  assert.equal((await h.post('consume', payload('consume', 2, 'former-key', 9), 2, 1)).status, 404);
  assert.equal(h.state().mutations, 1);
});

test('old App requests without a key keep the existing response and repeated-write semantics', async () => {
  const h = fixture();
  const first = await h.post('replenish', { addAmount: 2 });
  assert.deepEqual(first.body.data, { previousQuantity: 10, added: 2, currentQuantity: 12 });
  await h.post('replenish', { addAmount: 2 });
  assert.equal(h.state().items[0].quantity, 14);
  assert.equal(Object.keys(h.state().receipts).length, 0);
});
