const $ = (s, r = document) => r.querySelector(s);
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
let S = { bins: [], trucks: [], route: {stops: []}, an: {} };
const LABEL = { OK: 'OK', FILLING: 'FILLING', NEEDS_COLLECTION: 'COLLECT', OVERFLOW: 'OVERFLOW' };
const TABS = new Set(['dashboard', 'bins', 'route', 'fleet', 'impact', 'about']);

async function api(path, data, method) {
  const opt = {};
  if (method) opt.method = method;
  if (data) {
    opt.method = method || 'POST';
    opt.headers = { 'Content-Type': 'application/x-www-form-urlencoded' };
    opt.body = new URLSearchParams(data);
  }
  const r = await fetch('/api/' + path, opt), j = await r.json();
  if (!r.ok) throw new Error(j.error || 'Request failed');
  return j;
}
function toast(msg, err) { const t = $('#toast'); t.textContent = msg; t.className = 'show' + (err ? ' err' : ''); clearTimeout(toast.t); toast.t = setTimeout(() => t.className = '', 2800); }
const act = fn => async (...a) => { try { await fn(...a); await load(); } catch (e) { toast(e.message, true); } };
const eta = m => m < 0 ? '-' : m < 1 ? '<1 min' : m > 120 ? '>2 h' : Math.round(m) + ' min';
const ago = ms => { if (!ms) return 'never'; const s = Math.max(0, Math.floor((Date.now() - ms) / 1000)); return s < 60 ? s + 's ago' : Math.floor(s / 60) + 'm ago'; };

function sparkline(hist) {
  if (!hist || hist.length < 2) return '';
  const pts = hist.map((v, i) => `${(i / (hist.length - 1) * 74 + 1).toFixed(1)},${(22 - Math.min(100, Math.max(0, v)) * 0.2).toFixed(1)}`).join(' ');
  return `<svg class="spark" viewBox="0 0 76 24" aria-label="Fill history"><polyline points="${pts}" fill="none" stroke="#1f8a4c" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"/></svg>`;
}

async function load() {
  [S.bins, S.trucks, S.route, S.an] = await Promise.all([api('bins'), api('trucks'), api('route'), api('analytics')]);
  render();
}
function render() {
  const a = S.an;
  $('#stats').innerHTML = [
    ['', a.bins, 'Monitored bins'], ['amber', a.needCollection, 'Need collection'], ['red', a.overflow, 'Overflow alerts'],
    ['', a.avgFill + '%', 'Average fill'], ['green', a.totalCollections, 'Bins collected']
  ].map(([c, v, l]) => `<div class="stat ${c}"><b>${v}</b><span>${l}</span></div>`).join('');
  $('#impactStats').innerHTML = [
    ['green', a.kmSaved + ' km', 'Distance saved'], ['green', a.fuelSavedL + ' L', 'Fuel saved'], ['green', a.co2SavedKg + ' kg', 'CO₂ avoided'],
    ['', a.kmDriven + ' km', 'Distance driven']
  ].map(([c, v, l]) => `<div class="stat ${c}"><b>${v}</b><span>${l}</span></div>`).join('');

  $('#chArea').innerHTML = Object.entries(a.areaAvg || {}).map(([k, v]) => `<div class="bar"><span>${esc(k)}</span><i style="width:${v / 100 * 70}%"></i><b>${v}%</b></div>`).join('') || '<div class="empty">No bins monitored.</div>';
  $('#log').innerHTML = (a.log || []).map(l => `<div>${new Date(l.time).toLocaleTimeString()} - ${esc(l.message)}</div>`).join('') || '<div>No collections yet.</div>';

  const paused = !!a.simPaused;
  $('#simBtn').textContent = paused ? 'Resume sensors' : 'Pause sensors';
  const liveTag = $('#liveTag');
  liveTag.textContent = paused ? '● sensors paused' : '● sensors live';
  liveTag.className = 'live' + (paused ? ' paused' : '');

  const bar = $('#alertbar'), over = S.bins.filter(b => b.state === 'OVERFLOW'), lowBat = S.bins.filter(b => b.lowBattery);
  const alerts = [];
  if (over.length) alerts.push(`OVERFLOW ALERT: ${over.map(b => b.name).slice(0, 3).join(', ')}${over.length > 3 ? ' +' + (over.length - 3) + ' more' : ''} - dispatch a truck`);
  if (lowBat.length) alerts.push(`LOW BATTERY: ${lowBat.map(b => b.name).slice(0, 3).join(', ')}${lowBat.length > 3 ? ' +' + (lowBat.length - 3) + ' more' : ''}`);
  bar.hidden = !alerts.length;
  bar.textContent = alerts.join('  |  ');

  syncAreaFilter();
  renderBins();
  renderMap('#mapDash', false);
  renderMap('#mapRoute', true);
  renderRoute();
  renderTrucks();
}

function syncAreaFilter() {
  const sel = $('#binAreaFilter');
  if (!sel || document.activeElement === sel) return;
  const prev = sel.value;
  const areas = [...new Set(S.bins.map(b => b.area))].sort();
  sel.innerHTML = '<option value="">All areas</option>' + areas.map(a => `<option value="${esc(a)}">${esc(a)}</option>`).join('');
  if (areas.includes(prev)) sel.value = prev;
}

function renderBins() {
  if (document.activeElement && document.activeElement.closest('#binList')) return;   // don't wipe an input being typed in
  const q = ($('#binSearch')?.value || '').trim().toLowerCase();
  const area = $('#binAreaFilter')?.value || '';
  const type = $('#binTypeFilter')?.value || '';
  const state = $('#binStateFilter')?.value || '';

  const filtered = S.bins.filter(b =>
    (!q || b.name.toLowerCase().includes(q) || b.area.toLowerCase().includes(q)) &&
    (!area || b.area === area) &&
    (!type || b.type === type) &&
    (!state || b.state === state)
  ).sort((a, b) => b.fill - a.fill);

  $('#binList').innerHTML = filtered.map(b => `
    <div class="bin">
      <div><b>${esc(b.name)}</b><span class="badge ${b.state}">${LABEL[b.state]}</span>${b.lowBattery ? '<span class="badge lowbat">LOW BAT</span>' : ''}
        <small>${esc(b.area)} &middot; ${esc(b.type)} &middot; battery ${b.battery}% &middot; full in ~${eta(b.minutesToFull)}</small>
        <small>Reading ${ago(b.lastReading)} &middot; Last emptied: ${ago(b.lastCollected)}</small></div>
      <div class="bin-right">${sparkline(b.history)}<b>${b.fill}%</b></div>
      <div class="meter"><i class="${b.state}" style="width:${b.fill}%"></i></div>
      <div class="binact">
        <button class="ghost" onclick="collect(${b.id})" ${b.fill < 1 ? 'disabled' : ''}>Collect now</button>
        <input type="number" id="lv${b.id}" min="0" max="100" step="any" placeholder="%">
        <button class="ghost" onclick="sensor(${b.id})">Send sensor reading</button>
        ${b.battery < 100 ? `<button class="ghost" onclick="recharge(${b.id})">Recharge battery</button>` : ''}
        <button class="ghost danger" onclick="removeBin(${b.id})">Delete</button>
      </div>
    </div>`).join('') || '<div class="empty">No bins match the current filter.</div>';
}

function renderMap(sel, withRoute) {
  const stops = S.route.stops || [], d = S.route.depot || [50, 92];
  let svg = '';
  if (withRoute && stops.length) {
    const pts = [d, ...stops.map(s => [s.x, s.y]), d].map(p => p.join(',')).join(' ');
    svg = `<svg viewBox="0 0 100 100" preserveAspectRatio="none"><polyline points="${pts}" fill="none" stroke="#2563eb" stroke-width=".6" stroke-dasharray="1.5 1" vector-effect="non-scaling-stroke" style="stroke-width:3px"/></svg>`;
  }
  $(sel).innerHTML = svg + `<div class="pin depot" style="left:${d[0]}%;top:${d[1]}%" title="Depot"></div>` +
    S.bins.map(b => { const i = withRoute ? stops.findIndex(s => s.id === b.id) + 1 : 0;
      return `<div class="pin ${b.state}" style="left:${b.x}%;top:${b.y}%" title="${esc(b.name)} - ${b.fill}%">${i || ''}</div>`; }).join('');
}

function renderRoute() {
  const curSel = $('#truckSel');
  if (curSel && document.activeElement === curSel) return;   // don't overwrite while user picks a truck
  const prevTruck = curSel ? curSel.value : '';
  const r = S.route;
  const available = S.trucks.filter(t => t.status !== 'MAINTENANCE');
  $('#routeInfo').innerHTML = `<h2>${r.stops.length} bins to collect</h2>
    <div class="cmp"><div><b>${r.optimisedKm} km</b><span>Optimised route</span></div><div><b>${r.traditionalKm} km</b><span>Visit every bin</span></div><div><b>${r.kmSaved} km</b><span>Saved</span></div></div>
    <div class="row"><span>Dispatch truck:</span><span><select id="truckSel" style="width:auto;margin:0">${S.trucks.map(t => `<option value="${t.id}" ${t.status === 'MAINTENANCE' ? 'disabled' : ''}>${esc(t.name)} (${esc(t.driver)})${t.status === 'MAINTENANCE' ? ' - MAINTENANCE' : ''}</option>`).join('')}</select>
    <button class="primary" onclick="dispatch()" ${r.stops.length && available.length ? '' : 'disabled'}>Dispatch</button></span></div>
    ${r.stops.map((s, i) => `<div class="stop"><b class="n">${i + 1}</b><div><b>${esc(s.name)}</b> - ${s.fill}%<br><small>${esc(s.area)} - ${esc(s.type)}</small></div></div>`).join('') || '<div class="empty">All bins are below 70% - no trip needed. That is the saving.</div>'}
    ${r.binsSkipped ? `<p class="empty">${r.binsSkipped} bins skipped (not full yet).</p>` : ''}`;
  const newSel = $('#truckSel');
  if (newSel && prevTruck && [...newSel.options].some(o => o.value === prevTruck && !o.disabled)) {
    newSel.value = prevTruck;
  }
}

function renderTrucks() {
  $('#truckList').innerHTML = S.trucks.map(t => {
    const nextStatus = t.status === 'MAINTENANCE' ? 'IDLE' : 'MAINTENANCE';
    const nextLabel = t.status === 'MAINTENANCE' ? 'Set Idle' : 'Maintenance';
    return `<div class="row">
      <div><b>${esc(t.name)}</b><span class="badge ${t.status}">${t.status}</span><small>Driver: ${esc(t.driver)}</small></div>
      <div class="truck-actions">
        <div style="text-align:right"><b>${t.binsCollected}</b> bins<small>${t.kmDriven} km driven</small></div>
        <button class="ghost" onclick="toggleTruck(${t.id}, '${nextStatus}')">${nextLabel}</button>
        <button class="ghost danger" onclick="removeTruck(${t.id})">Delete</button>
      </div>
    </div>`;
  }).join('') || '<div class="empty">No trucks in fleet.</div>';
}

window.collect = act(async id => { await api(`bins/${id}/collect`, {}); toast('Bin emptied'); });
window.sensor = act(async id => { const v = $('#lv' + id).value; if (v === '') throw new Error('Enter a fill level'); await api(`bins/${id}/sensor`, { level: v }); toast('Sensor reading received'); });
window.recharge = act(async id => { await api(`bins/${id}/recharge`, {}); toast('Sensor battery recharged'); });
window.removeBin = act(async id => { const b = S.bins.find(x => x.id === id); await api(`bins/${id}`, null, 'DELETE'); toast(`Removed ${b ? b.name : 'bin'}`); });
window.toggleTruck = act(async (id, status) => { await api(`trucks/${id}/status`, { status }); toast(`Truck status set to ${status}`); });
window.removeTruck = act(async id => { const t = S.trucks.find(x => x.id === id); await api(`trucks/${id}`, null, 'DELETE'); toast(`Removed ${t ? t.name : 'truck'}`); });
window.dispatch = act(async () => { const r = await api('route/dispatch', { truckId: $('#truckSel').value }); toast(`${r.truck} collected ${r.collected} bins over ${r.km} km`); });

$('#simBtn').addEventListener('click', act(async () => {
  const paused = !S.an.simPaused;
  await api('sim', { paused: String(paused) });
  toast(paused ? 'Sensor simulation paused' : 'Sensor simulation resumed');
}));
$('#resetBtn').addEventListener('click', act(async () => {
  await api('reset', {});
  toast('Demo data reset');
}));

function renderPickPin(x, y) {
  $('#mapPick').innerHTML = `<div class="pin OK" style="left:${x}%;top:${y}%"></div>`;
}
function formHandler(sel, path, after) {
  $(sel).addEventListener('submit', act(async e => { e.preventDefault(); await api(path, Object.fromEntries(new FormData(e.target))); e.target.reset(); after?.(); }));
}
formHandler('#binForm', 'bins', () => { toast('Bin added'); renderPickPin(50, 50); });
formHandler('#truckForm', 'trucks', () => toast('Truck added'));
$('#mapPick').addEventListener('click', e => {
  const r = e.currentTarget.getBoundingClientRect();
  const x = ((e.clientX - r.left) / r.width * 100).toFixed(1), y = ((e.clientY - r.top) / r.height * 100).toFixed(1);
  $('#binForm [name=x]').value = x; $('#binForm [name=y]').value = y;
  renderPickPin(x, y);
});
renderPickPin(50, 50);

['#binSearch', '#binAreaFilter', '#binTypeFilter', '#binStateFilter'].forEach(sel => {
  $(sel).addEventListener(sel === '#binSearch' ? 'input' : 'change', renderBins);
});

function show(tab) {
  const target = TABS.has(tab) ? tab : 'dashboard';
  document.querySelectorAll('.tab').forEach(t => t.classList.toggle('active', t.id === target));
  document.querySelectorAll('#nav button').forEach(b => b.classList.toggle('active', b.dataset.tab === target));
  location.hash = target;
}
$('#nav').addEventListener('click', e => e.target.dataset.tab && show(e.target.dataset.tab));
if (location.hash) show(location.hash.slice(1));
load().catch(e => toast(e.message, true));
setInterval(() => load().catch(() => {}), 3000);   // sensors report every 3 s
