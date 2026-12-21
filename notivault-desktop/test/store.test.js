import test from 'node:test';
import assert from 'node:assert/strict';
import { Vault } from '../src/main/store.js';

const n = (key, extra = {}) => ({ key, appId: 'app.a', appName: 'App A', title: 'Hi', body: 'there', time: 1000, ...extra });

test('saves once per key, searches, counts apps', () => {
  const v = new Vault(':memory:');
  assert.ok(v.add(n('k1')));
  assert.equal(v.add(n('k1')), null);
  v.add(n('k2', { appId: 'app.b', appName: 'App B', title: '50% off_sale', body: 'Pizza', time: 2000 }));
  assert.equal(v.total(), 2);
  assert.deepEqual(v.list({ query: 'pizza' }).map((r) => r.key), ['k2']);
  assert.deepEqual(v.list({ query: '50%' }).map((r) => r.key), ['k2']);
  assert.deepEqual(v.list({ query: '%' }).map((r) => r.key), ['k2']); // % is literal, not a wildcard
  assert.deepEqual(v.list({ appId: 'app.a' }).map((r) => r.key), ['k1']);
  assert.deepEqual(v.list().map((r) => r.key), ['k2', 'k1']);
  assert.deepEqual(v.list({ before: 2000 }).map((r) => r.key), ['k1']);
  assert.deepEqual(v.apps().map((a) => [a.app_id, a.count]), [['app.a', 1], ['app.b', 1]]);
});

test('deleted entries are not saved again', () => {
  const v = new Vault(':memory:');
  const row = v.add(n('k1'));
  v.remove(row.id);
  assert.equal(v.add(n('k1')), null);
  assert.ok(v.add(n('k2')));
});

test('delete app / delete all ignore re-sent old notifications but keep new ones', () => {
  const v = new Vault(':memory:');
  v.add(n('k1')); v.add(n('k2', { appId: 'app.b' }));
  v.removeApp('app.a', 5000);
  assert.equal(v.add(n('k1')), null);
  assert.ok(v.add(n('k3', { time: 6000 })));
  v.removeAll(7000);
  assert.equal(v.add(n('k4', { appId: 'app.b', time: 6500 })), null);
  assert.ok(v.add(n('k5', { appId: 'app.b', time: 7500 })));
});

test('prune keeps recent, 0 keeps forever', () => {
  const v = new Vault(':memory:');
  const day = 86400000, now = 100 * day;
  v.add(n('old', { time: now - 40 * day })); v.add(n('new', { time: now - day }));
  assert.equal(v.prune(0, now), 0);
  assert.equal(v.prune(30, now), 1);
  assert.deepEqual(v.list().map((r) => r.key), ['new']);
});
