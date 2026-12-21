'use strict';
const $ = (s) => document.querySelector(s);
const el = (tag, cls, text) => {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (text != null) e.textContent = text;
  return e;
};

const state = { appId: null, query: '', items: [], selected: null, settings: null, apps: [], keepChoices: [] };

// ---------- start / lock ----------

async function boot() {
  const s = await vault.state();
  state.keepChoices = s.keepChoices;
  $('#about').textContent = `NotiVault ${s.version} for ${s.platform === 'win32' ? 'Windows' : s.platform === 'linux' ? 'Linux' : s.platform}`;
  showStatus(s.status);
  if (s.locked) showLock(); else await openVault();
}

function showLock() {
  $('#app').hidden = true;
  $('#settings').open && $('#settings').close();
  // Clear what was on screen so nothing is left in the page while it's locked.
  $('#list').replaceChildren(); $('#detail').replaceChildren(); $('#apps').replaceChildren();
  state.items = []; state.selected = null;
  $('#lock').hidden = false;
  $('#lock-error').hidden = true;
  $('#lock-pin').value = '';
  $('#lock-pin').focus();
}

$('#lock-form').addEventListener('submit', async (e) => {
  e.preventDefault();
  if (await vault.unlock($('#lock-pin').value)) {
    $('#lock').hidden = true;
    await openVault();
  } else {
    $('#lock-error').hidden = false;
    $('#lock-pin').select();
  }
});

async function openVault() {
  state.settings = await vault.settings();
  $('#app').hidden = false;
  await Promise.all([loadApps(), loadList()]);
  $('#search').focus();
}

vault.onLocked(showLock);
vault.onStatus(showStatus);
vault.onSettings((s) => { state.settings = s; renderStatusExtra(); fillSettings(); });

let lastStatus = null;
function showStatus(s) { lastStatus = s; renderStatusExtra(); }
function renderStatusExtra() {
  const box = $('#status');
  const paused = state.settings?.paused;
  box.className = 'status ' + (paused ? 'warn' : lastStatus?.ok ? 'ok' : 'bad');
  box.textContent = paused ? 'Paused' : lastStatus?.text || '';
  box.title = box.textContent;
}

// ---------- apps sidebar ----------

async function loadApps() {
  state.apps = await vault.apps();
  renderApps();
}

function renderApps() {
  const nav = $('#apps');
  const total = state.apps.reduce((n, a) => n + a.count, 0);
  const items = [{ app_id: null, app_name: 'All apps', count: total }, ...state.apps];
  nav.replaceChildren(...items.map((a) => {
    const b = el('button', 'app-item' + (a.app_id === state.appId ? ' active' : ''));
    b.append(a.app_id ? avatar(a.app_name, a.app_id) : el('span', 'avatar all', '★'), el('span', 'name', a.app_name), el('span', 'count', a.count));
    b.title = a.app_name;
    b.addEventListener('click', () => { state.appId = a.app_id; renderApps(); loadList(); });
    return b;
  }));
}

function avatar(name, id) {
  const a = el('span', 'avatar', (name || '?').trim().charAt(0).toUpperCase());
  let h = 0;
  for (const c of id || name) h = (h * 31 + c.charCodeAt(0)) >>> 0;
  a.style.setProperty('--hue', String(h % 360));
  return a;
}

// ---------- list ----------

let searchTimer;
$('#search').addEventListener('input', () => {
  clearTimeout(searchTimer);
  searchTimer = setTimeout(() => { state.query = $('#search').value; loadList(); }, 150);
});

async function loadList() {
  state.items = await vault.list({ query: state.query, appId: state.appId, limit: 300 });
  state.hasMore = state.items.length === 300;
  renderList();
  if (state.selected && !state.items.some((i) => i.id === state.selected.id)) select(null);
  else if (!state.selected && state.items.length) select(state.items[0]);
}

async function loadMore() {
  const last = state.items[state.items.length - 1];
  if (!last) return;
  const more = await vault.list({ query: state.query, appId: state.appId, limit: 300, before: last.time });
  state.items.push(...more);
  state.hasMore = more.length === 300;
  renderList();
}

function matches(n) {
  if (state.appId && n.app_id !== state.appId) return false;
  const hay = (n.title + '\n' + n.body + '\n' + n.app_name).toLowerCase();
  return state.query.trim().toLowerCase().split(/\s+/).filter(Boolean).every((w) => hay.includes(w));
}

vault.onNew(async (n) => {
  const i = state.apps.findIndex((a) => a.app_id === n.app_id);
  if (i >= 0) state.apps[i].count++; else state.apps.push({ app_id: n.app_id, app_name: n.app_name, count: 1 });
  state.apps.sort((a, b) => b.count - a.count);
  renderApps();
  if (matches(n)) {
    state.items.unshift(n);
    state.items.sort((a, b) => b.time - a.time || b.id - a.id);
    renderList();
    if (!state.selected) select(n);
  }
});

function dayLabel(t) {
  const d = new Date(t), today = new Date();
  const start = (x) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
  const diff = Math.round((start(today) - start(d)) / 86400000);
  if (diff === 0) return 'Today';
  if (diff === 1) return 'Yesterday';
  return d.toLocaleDateString(undefined, { weekday: diff < 7 ? 'long' : undefined, day: 'numeric', month: 'long',
    year: d.getFullYear() === today.getFullYear() ? undefined : 'numeric' });
}
const timeLabel = (t) => new Date(t).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' });

function renderList() {
  const list = $('#list');
  if (!state.items.length) {
    const empty = el('div', 'empty');
    empty.append(el('div', 'logo big muted'),
      el('p', 'empty-title', state.query || state.appId ? 'Nothing matches' : 'No notifications yet'),
      el('p', 'hint', state.query || state.appId ? 'Try other words, or pick "All apps".'
        : 'New notifications are saved here as they arrive, even after you clear them.'));
    list.replaceChildren(empty);
    return;
  }
  const frag = document.createDocumentFragment();
  let day = null;
  for (const n of state.items) {
    const d = dayLabel(n.time);
    if (d !== day) { frag.append(el('h4', 'day', d)); day = d; }
    const row = el('button', 'item' + (state.selected?.id === n.id ? ' active' : ''));
    row.dataset.id = n.id;
    const text = el('div', 'item-text');
    const head = el('div', 'item-head');
    head.append(el('span', 'item-app', n.app_name), el('span', 'item-time', timeLabel(n.time)));
    text.append(head, el('div', 'item-title', n.title), el('div', 'item-body', n.body.split('\n')[0]));
    row.append(avatar(n.app_name, n.app_id), text);
    row.addEventListener('click', () => select(n));
    frag.append(row);
  }
  if (state.hasMore) {
    const more = el('button', 'ghost more', 'Show older');
    more.addEventListener('click', loadMore);
    frag.append(more);
  }
  list.replaceChildren(frag);
}

// ---------- detail ----------

function select(n) {
  state.selected = n;
  for (const r of document.querySelectorAll('.item')) r.classList.toggle('active', n && r.dataset.id === String(n.id));
  const box = $('#detail');
  if (!n) { box.replaceChildren(); return; }
  const head = el('div', 'detail-head');
  const who = el('div');
  who.append(el('div', 'detail-app', n.app_name),
    el('div', 'hint', new Date(n.time).toLocaleString(undefined, { dateStyle: 'full', timeStyle: 'short' })));
  head.append(avatar(n.app_name, n.app_id), who);

  const actions = el('div', 'actions');
  const copy = el('button', null, 'Copy');
  copy.addEventListener('click', async () => {
    await vault.copy(n.body ? `${n.title}\n${n.body}` : n.title);
    copy.textContent = 'Copied'; setTimeout(() => { copy.textContent = 'Copy'; }, 1200);
  });
  const only = el('button', 'ghost', 'Show only this app');
  only.addEventListener('click', () => { state.appId = n.app_id; renderApps(); loadList(); });
  const del = el('button', 'danger', 'Delete');
  del.addEventListener('click', async () => {
    await vault.remove(n.id);
    const idx = state.items.findIndex((i) => i.id === n.id);
    state.items.splice(idx, 1);
    const a = state.apps.find((x) => x.app_id === n.app_id);
    if (a && --a.count <= 0) state.apps.splice(state.apps.indexOf(a), 1);
    renderApps(); renderList();
    select(state.items[Math.min(idx, state.items.length - 1)] || null);
  });
  actions.append(copy, only, del);

  box.replaceChildren(head, el('h2', 'detail-title', n.title), el('p', 'detail-body', n.body), actions);
}

document.addEventListener('keydown', (e) => {
  if ($('#app').hidden || $('#settings').open) return;
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'f') { e.preventDefault(); $('#search').select(); return; }
  if (e.key !== 'ArrowDown' && e.key !== 'ArrowUp') return;
  if (document.activeElement?.tagName === 'INPUT' && document.activeElement.type !== 'search') return;
  e.preventDefault();
  const i = state.items.findIndex((x) => x.id === state.selected?.id);
  const next = state.items[Math.max(0, Math.min(state.items.length - 1, i + (e.key === 'ArrowDown' ? 1 : -1)))];
  if (next) { select(next); document.querySelector(`.item[data-id="${next.id}"]`)?.scrollIntoView({ block: 'nearest' }); }
});

// ---------- settings ----------

$('#open-settings').addEventListener('click', async () => {
  state.settings = await vault.settings();
  state.apps = await vault.apps();
  fillSettings();
  $('#pin-msg').textContent = '';
  $('#settings').showModal();
});

function keepLabel(d) { return d === 0 ? 'Forever' : d === 365 ? '1 year' : `${d} days`; }

function fillSettings() {
  const s = state.settings;
  if (!s) return;
  const keep = $('#set-keep');
  keep.replaceChildren(...state.keepChoices.map((d) => { const o = el('option', null, keepLabel(d)); o.value = d; return o; }));
  keep.value = String(s.keepDays);
  $('#set-paused').checked = s.paused;
  $('#set-login').checked = s.startAtLogin;
  $('#remove-pin').hidden = !s.hasPin;
  $('#save-pin').textContent = s.hasPin ? 'Change PIN' : 'Set PIN';

  // Apps you've seen plus anything already excluded (it may have no saved entries left).
  const known = new Map(state.apps.map((a) => [a.app_id, a.app_name]));
  for (const id of s.excluded) if (!known.has(id)) known.set(id, id);
  const box = $('#set-excluded');
  if (!known.size) { box.replaceChildren(el('p', 'hint', 'Apps appear here once they send a notification.')); return; }
  box.replaceChildren(...[...known].sort((a, b) => a[1].localeCompare(b[1])).map(([id, name]) => {
    const row = el('label', 'row');
    const cb = el('input'); cb.type = 'checkbox'; cb.checked = s.excluded.includes(id);
    cb.addEventListener('change', async () => {
      const alsoDelete = cb.checked && known.has(id) && state.apps.some((a) => a.app_id === id)
        && confirm(`Also delete what's already saved from ${name}?`);
      state.settings = await vault.exclude(id, cb.checked, alsoDelete);
      if (alsoDelete) { if (state.appId === id) state.appId = null; await Promise.all([loadApps(), loadList()]); }
    });
    row.append(avatar(name, id), el('span', 'name', name), cb);
    return row;
  }));
}

$('#set-keep').addEventListener('change', async (e) => {
  const d = Number(e.target.value);
  if (d && !confirm(`Delete notifications older than ${keepLabel(d)} now, and from then on?`)) { fillSettings(); return; }
  state.settings = await vault.set('keepDays', d);
  await Promise.all([loadApps(), loadList()]);
});
$('#set-paused').addEventListener('change', async (e) => { state.settings = await vault.set('paused', e.target.checked); renderStatusExtra(); });
$('#set-login').addEventListener('change', async (e) => { state.settings = await vault.set('startAtLogin', e.target.checked); });

$('#save-pin').addEventListener('click', async () => {
  const pin = $('#set-pin').value.trim();
  if (!/^\d{4,12}$/.test(pin)) { $('#pin-msg').textContent = 'A PIN is 4 to 12 digits.'; return; }
  state.settings = await vault.setPin(pin);
  $('#set-pin').value = '';
  $('#pin-msg').textContent = 'PIN set. NotiVault locks when you close its window.';
  fillSettings();
});
$('#remove-pin').addEventListener('click', async () => {
  state.settings = await vault.setPin(null);
  $('#pin-msg').textContent = 'PIN removed.';
  fillSettings();
});
$('#open-folder').addEventListener('click', () => vault.openDataFolder());
$('#delete-all').addEventListener('click', async () => {
  if (await vault.deleteAll()) { state.appId = null; $('#settings').close(); await Promise.all([loadApps(), loadList()]); }
});

boot();
