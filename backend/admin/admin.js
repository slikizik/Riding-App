/* Riding admin: plain JavaScript, no build step. Talks to /v1/admin on the same server. */
(() => {
  'use strict';

  const TZ = 'Africa/Gaborone';
  const app = document.getElementById('app');

  // ---------------------------------------------------------------------------
  // Helpers
  // ---------------------------------------------------------------------------
  /** Builds DOM nodes. Text is always set as text, never as HTML, so user data can't inject markup. */
  function h(tag, attrs, ...children) {
    const el = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs || {})) {
      if (v === null || v === undefined || v === false) continue;
      if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
      else if (k === 'class') el.className = v;
      else el.setAttribute(k, v === true ? '' : v);
    }
    for (const c of children.flat(Infinity)) {
      if (c === null || c === undefined || c === false) continue;
      el.append(c instanceof Node ? c : document.createTextNode(String(c)));
    }
    return el;
  }

  const money = (thebe, currency = 'BWP') => {
    const n = (Number(thebe) / 100).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
    return currency === 'BWP' ? `P${n}` : `${currency} ${n}`;
  };
  const when = (iso) => (iso ? new Date(iso).toLocaleString('en-GB', { timeZone: TZ, day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }) : '');
  const clock = (iso) => (iso ? new Date(iso).toLocaleTimeString('en-GB', { timeZone: TZ, hour: '2-digit', minute: '2-digit', second: '2-digit' }) : '');
  const phone = (p) => (p && /^\+267\d{8}$/.test(p) ? `+267 ${p.slice(4, 6)} ${p.slice(6, 9)} ${p.slice(9)}` : p || '');
  const startOfToday = () => {
    const now = new Date();
    const local = new Date(now.toLocaleString('en-US', { timeZone: TZ }));
    return new Date(now.getTime() - (local.getHours() * 3600 + local.getMinutes() * 60 + local.getSeconds()) * 1000 - local.getMilliseconds());
  };

  const STATUS = {
    searching: ['Searching', 'info'],
    driver_assigned: ['Driver on the way', 'info'],
    driver_arrived: ['Driver waiting', 'warn'],
    in_progress: ['On trip', 'good'],
    completed: ['Completed', 'good'],
    cancelled: ['Cancelled', 'bad'],
    no_drivers: ['No driver found', 'warn'],
    pending: ['Pending', 'warn'],
    approved: ['Approved', 'good'],
    rejected: ['Rejected', 'bad'],
    suspended: ['Suspended', 'bad'],
  };
  const pill = (status) => {
    const [label, tone] = STATUS[status] || [status, ''];
    return h('span', { class: `pill ${tone}` }, label);
  };

  // Settings that should survive a reload; storage can be unavailable (private mode)
  const store = {
    get(k) { try { return JSON.parse(localStorage.getItem(k)); } catch { return null; } },
    set(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch { /* ignore */ } },
    del(k) { try { localStorage.removeItem(k); } catch { /* ignore */ } },
  };

  // ---------------------------------------------------------------------------
  // Colour themes: the same six as the apps. Colours live in admin.css.
  // ---------------------------------------------------------------------------
  const THEMES = [
    ['kalahari', 'Kalahari', '#b4441e'],
    ['okavango', 'Okavango', '#0f766e'],
    ['pula', 'Pula', '#1d4e89'],
    ['jacaranda', 'Jacaranda', '#6d28d9'],
    ['mopane', 'Mopane', '#e3a008'],
    ['night', 'Night', '#15110d'],
  ];
  let theme = THEMES.some(([id]) => id === store.get('admin.theme')) ? store.get('admin.theme') : 'kalahari';
  const applyTheme = () => { document.documentElement.dataset.theme = theme; };
  applyTheme();
  const cssVar = (name) => getComputedStyle(document.documentElement).getPropertyValue(name).trim();

  /** Row of colour swatches; the page restyles itself straight away */
  function themePicker() {
    const row = h('div', { class: 'themes', role: 'radiogroup', 'aria-label': 'Colour theme' });
    const draw = () => row.replaceChildren(...THEMES.map(([id, name, color]) =>
      h('button', {
        type: 'button', class: `swatch${id === theme ? ' on' : ''}`, style: `background:${color}`,
        title: name, 'aria-label': `${name} theme`, role: 'radio', 'aria-checked': String(id === theme),
        onclick: () => {
          theme = id;
          store.set('admin.theme', id);
          applyTheme();
          draw();
          if (mapInstance) render(); // the map draws its own colours
        },
      })));
    draw();
    return row;
  }

  /** Map-pin logo, built from fixed markup (no user data) */
  function brandMark() {
    const mark = h('span', { class: 'brand-mark', 'aria-hidden': 'true' });
    mark.innerHTML = '<svg viewBox="0 0 24 24"><path fill="currentColor" d="M12 2a7 7 0 0 0-7 7c0 5.25 7 13 7 13s7-7.75 7-13a7 7 0 0 0-7-7zm0 9.5A2.5 2.5 0 1 1 12 6.5a2.5 2.5 0 0 1 0 5z"/></svg>';
    return mark;
  }

  // ---------------------------------------------------------------------------
  // API with automatic sign-in refresh
  // ---------------------------------------------------------------------------
  let session = store.get('admin.session'); // { accessToken, refreshToken, user }

  class ApiError extends Error {
    constructor(code, message, status) { super(message); this.code = code; this.status = status; }
  }

  async function rawCall(method, path, body, token) {
    let res;
    try {
      res = await fetch(path, {
        method,
        headers: { ...(body ? { 'Content-Type': 'application/json' } : {}), ...(token ? { Authorization: `Bearer ${token}` } : {}) },
        body: body ? JSON.stringify(body) : undefined,
      });
    } catch {
      throw new ApiError('NETWORK', "Can't reach the server. Check your connection.", 0);
    }
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new ApiError(data.error?.code || `HTTP_${res.status}`, data.error?.message || `Request failed (${res.status})`, res.status);
    return data;
  }

  let refreshing = null;
  async function refreshSession() {
    if (!session?.refreshToken) throw new ApiError('UNAUTHORIZED', 'Please sign in', 401);
    refreshing ||= rawCall('POST', '/v1/auth/refresh', { refreshToken: session.refreshToken })
      .then((r) => { session = { accessToken: r.accessToken, refreshToken: r.refreshToken, user: r.user }; store.set('admin.session', session); })
      .finally(() => { refreshing = null; });
    return refreshing;
  }

  async function api(method, path, body) {
    try {
      return await rawCall(method, path, body, session?.accessToken);
    } catch (e) {
      if (e.status !== 401 || path.startsWith('/v1/auth/')) throw e;
      try { await refreshSession(); } catch { signOut(); throw e; }
      return rawCall(method, path, body, session?.accessToken);
    }
  }

  function signOut() {
    if (session?.refreshToken) rawCall('POST', '/v1/auth/logout', { refreshToken: session.refreshToken }).catch(() => {});
    session = null;
    store.del('admin.session');
    stopTimers();
    location.hash = '';
    render();
  }

  // ---------------------------------------------------------------------------
  // Sign-in
  // ---------------------------------------------------------------------------
  function loginView() {
    let phoneValue = '';
    let normalized = '';
    const err = h('div', { class: 'notice error', hidden: true });
    const showError = (m) => { err.textContent = m; err.hidden = !m; };
    const card = h('form', { class: 'card' });

    function phoneStep() {
      const input = h('input', { type: 'tel', placeholder: '71 234 567', autocomplete: 'tel', required: true, value: phoneValue });
      const btn = h('button', { class: 'btn primary', type: 'submit' }, 'Send code');
      card.replaceChildren(
        h('div', { class: 'brand' }, brandMark(), 'Riding admin'),
        h('h1', {}, 'Welcome back'),
        h('div', { class: 'sub' }, 'Sign in with an admin mobile number. We\'ll send you a code by SMS.'),
        err,
        h('label', {}, 'Mobile number', h('div', { class: 'phone' }, h('span', {}, '+267'), input)),
        btn,
      );
      card.onsubmit = async (ev) => {
        ev.preventDefault();
        phoneValue = input.value.trim();
        btn.disabled = true;
        showError('');
        try {
          normalized = (await rawCall('POST', '/v1/auth/otp/request', { phone: phoneValue })).phone;
          codeStep();
        } catch (e) { showError(e.message); } finally { btn.disabled = false; }
      };
      input.focus();
    }

    function codeStep() {
      const input = h('input', { type: 'text', inputmode: 'numeric', autocomplete: 'one-time-code', maxlength: '6', placeholder: '6-digit code', required: true });
      const btn = h('button', { class: 'btn primary', type: 'submit' }, 'Sign in');
      card.replaceChildren(
        h('h1', {}, 'Enter the code'),
        h('div', { class: 'sub' }, `Sent to ${phone(normalized)}`),
        err,
        h('label', {}, 'Code', input),
        btn,
        h('button', { class: 'btn', type: 'button', onclick: () => { showError(''); phoneStep(); } }, 'Use another number'),
      );
      card.onsubmit = async (ev) => {
        ev.preventDefault();
        btn.disabled = true;
        showError('');
        try {
          const r = await rawCall('POST', '/v1/auth/otp/verify', { phone: normalized, code: input.value.trim() });
          if (!r.user.isAdmin) {
            rawCall('POST', '/v1/auth/logout', { refreshToken: r.refreshToken }).catch(() => {});
            showError('This number is not an admin.');
            return;
          }
          session = { accessToken: r.accessToken, refreshToken: r.refreshToken, user: r.user };
          store.set('admin.session', session);
          location.hash = '#/dashboard';
          render();
        } catch (e) { showError(e.message); } finally { btn.disabled = false; }
      };
      input.focus();
    }

    phoneStep();
    return h('div', { class: 'login' }, card, themePicker());
  }

  // ---------------------------------------------------------------------------
  // Shell and routing
  // ---------------------------------------------------------------------------
  const PAGES = [
    ['dashboard', 'Dashboard'],
    ['map', 'Live map'],
    ['drivers', 'Drivers'],
    ['rides', 'Rides'],
    ['users', 'Users'],
    ['prices', 'Prices'],
  ];
  let timers = [];
  let mapInstance = null;
  function stopTimers() {
    timers.forEach(clearInterval);
    timers = [];
    if (mapInstance) { mapInstance.remove(); mapInstance = null; }
  }
  const every = (ms, fn) => timers.push(setInterval(fn, ms));

  function route() {
    const [page = 'dashboard', ...rest] = location.hash.replace(/^#\/?/, '').split('?')[0].split('/');
    return { page, arg: rest.join('/') };
  }

  let pendingCount = 0;
  function shell(content) {
    const { page } = route();
    return h('div', { class: 'shell' },
      h('nav', { class: 'side' },
        h('div', { class: 'brand' }, brandMark(), 'Riding admin'),
        h('div', { class: 'nav' }, PAGES.map(([id, label]) =>
          h('a', { href: `#/${id}`, class: page === id ? 'active' : '' }, label,
            id === 'drivers' && pendingCount > 0 ? h('span', { class: 'count', title: 'Waiting for approval' }, pendingCount) : null))),
        h('div', { class: 'side-foot' },
          h('div', { class: 'who' }, session.user.name || 'Admin', h('div', { class: 'sub' }, phone(session.user.phone))),
          themeToggle(),
          h('button', { onclick: signOut }, 'Sign out'))),
      h('main', {}, content));
  }

  let themeOpen = false;
  function themeToggle() {
    const pop = h('div', { class: 'theme-pop', hidden: !themeOpen }, themePicker());
    const btn = h('button', { 'aria-expanded': String(themeOpen), onclick: () => {
      themeOpen = !themeOpen;
      pop.hidden = !themeOpen;
      btn.setAttribute('aria-expanded', String(themeOpen));
    } }, 'Colour theme');
    return [btn, pop];
  }

  async function render() {
    stopTimers();
    if (!session) { app.replaceChildren(loginView()); return; }
    const { page, arg } = route();
    const main = h('div', {}, h('div', { class: 'sub' }, 'Loading…'));
    app.replaceChildren(shell(main));
    try {
      const views = { dashboard, map: liveMap, drivers, rides, users, prices };
      const view = views[page] || dashboard;
      const content = await view(arg);
      main.replaceChildren(content);
    } catch (e) {
      if (!session) return;
      main.replaceChildren(h('div', { class: 'notice error' }, e.message));
    }
  }
  window.addEventListener('hashchange', render);

  const pageHead = (title, ...right) => h('div', { class: 'page-head' }, h('h1', {}, title), h('div', { class: 'btn-row' }, right));
  const notice = (text, tone = 'ok') => h('div', { class: `notice ${tone}` }, text);
  const table = (headers, rows, emptyText = 'Nothing here yet.') =>
    h('div', { class: 'table-wrap' },
      rows.length
        ? h('table', {}, h('thead', {}, h('tr', {}, headers.map((x) => (Array.isArray(x) ? h('th', { class: x[1] }, x[0]) : h('th', {}, x))))), h('tbody', {}, rows))
        : h('div', { class: 'empty' }, emptyText));

  // ---------------------------------------------------------------------------
  // Dashboard
  // ---------------------------------------------------------------------------
  async function dashboard() {
    const [stats, recent] = await Promise.all([
      api('GET', `/v1/admin/stats?from=${encodeURIComponent(startOfToday().toISOString())}`),
      api('GET', '/v1/admin/rides?limit=8'),
    ]);
    pendingCount = stats.driversPendingApproval;
    const by = stats.ridesByStatus;
    const active = (by.searching || 0) + (by.driver_assigned || 0) + (by.driver_arrived || 0) + (by.in_progress || 0);
    const tile = (label, value, href, attention) =>
      h(href ? 'a' : 'div', { class: `tile${attention ? ' attention' : ''}`, href }, h('div', { class: 'label' }, label), h('div', { class: 'value' }, value));
    every(30_000, () => { if (route().page === 'dashboard') render(); });
    return h('div', {},
      pageHead('Today', h('span', { class: 'sub' }, new Date().toLocaleDateString('en-GB', { timeZone: TZ, weekday: 'long', day: 'numeric', month: 'long' }))),
      h('div', { class: 'tiles' },
        tile('Completed rides', by.completed || 0, '#/rides'),
        tile('Happening now', active, '#/map'),
        tile('Cancelled', by.cancelled || 0),
        tile('No driver found', by.no_drivers || 0, null, (by.no_drivers || 0) > 0),
        tile('Fares collected', money(stats.gross)),
        tile('Commission earned', money(stats.commission)),
        tile('Drivers online', stats.driversOnline, '#/map'),
        tile('Drivers to approve', stats.driversPendingApproval, '#/drivers', stats.driversPendingApproval > 0)),
      h('h2', {}, 'Latest rides'),
      rideTable(recent.items));
  }

  // ---------------------------------------------------------------------------
  // Live map
  // ---------------------------------------------------------------------------
  async function liveMap() {
    const mapEl = h('div', { id: 'map' });
    const list = h('div', { class: 'card' }, h('div', { class: 'sub' }, 'Loading…'));
    const summary = h('div', { class: 'sub' });
    const view = h('div', {},
      pageHead('Live map', summary),
      h('div', { class: 'map-layout' },
        mapEl,
        h('div', { class: 'map-side' },
          h('div', { class: 'card legend' },
            h('span', {}, h('span', { class: 'dot free' }), 'Free driver'),
            h('span', {}, h('span', { class: 'dot busy' }), 'Driver on a trip'),
            h('span', {}, h('span', { class: 'dot waiting' }), 'Rider waiting')),
          list)));

    // The map needs to be in the page before it can draw
    setTimeout(() => {
      if (typeof maplibregl === 'undefined') { mapEl.replaceChildren(h('div', { class: 'empty' }, 'Map could not load.')); return; }
      const map = new maplibregl.Map({ container: mapEl, style: `https://tiles.openfreemap.org/styles/${theme === 'night' ? 'dark' : 'liberty'}`, center: [25.912, -24.654], zoom: 12 });
      mapInstance = map;
      map.addControl(new maplibregl.NavigationControl({ showCompass: false }));
      map.on('load', async () => {
        const c = { free: cssVar('--good'), busy: cssVar('--accent'), waiting: cssVar('--waiting'), ring: cssVar('--surface') };
        map.addSource('drivers', { type: 'geojson', data: { type: 'FeatureCollection', features: [] } });
        map.addSource('waiting', { type: 'geojson', data: { type: 'FeatureCollection', features: [] } });
        map.addLayer({ id: 'waiting', type: 'circle', source: 'waiting', paint: { 'circle-radius': 7, 'circle-color': c.waiting, 'circle-stroke-color': c.ring, 'circle-stroke-width': 2 } });
        map.addLayer({ id: 'drivers', type: 'circle', source: 'drivers', paint: { 'circle-radius': 8, 'circle-color': ['case', ['get', 'busy'], c.busy, c.free], 'circle-stroke-color': c.ring, 'circle-stroke-width': 2 } });
        const popup = new maplibregl.Popup({ closeButton: false, offset: 10 });
        for (const layer of ['drivers', 'waiting']) {
          map.on('mouseenter', layer, (e) => {
            map.getCanvas().style.cursor = 'pointer';
            popup.setLngLat(e.features[0].geometry.coordinates).setText(e.features[0].properties.label).addTo(map);
          });
          map.on('mouseleave', layer, () => { map.getCanvas().style.cursor = ''; popup.remove(); });
          map.on('click', layer, (e) => popup.setLngLat(e.features[0].geometry.coordinates).setText(e.features[0].properties.label).addTo(map));
        }
        await refresh(true);
        every(5_000, () => refresh(false));
      });

      async function refresh(fit) {
        let online, rides;
        try {
          [online, rides] = await Promise.all([api('GET', '/v1/admin/drivers/online'), api('GET', '/v1/admin/rides?active=true&limit=100')]);
        } catch { return; }
        if (!map.getSource('drivers')) return;
        const drivers = online.items.filter((d) => d.location);
        map.getSource('drivers').setData({
          type: 'FeatureCollection',
          features: drivers.map((d) => ({
            type: 'Feature',
            geometry: { type: 'Point', coordinates: [d.location.lng, d.location.lat] },
            properties: { busy: !!d.activeRide, label: `${d.name || 'Driver'} · ${d.plate || ''}${d.activeRide ? ' · on a trip' : ''}` },
          })),
        });
        const waiting = rides.items.filter((r) => r.status === 'searching' || r.status === 'driver_assigned' || r.status === 'driver_arrived');
        map.getSource('waiting').setData({
          type: 'FeatureCollection',
          features: waiting.map((r) => ({
            type: 'Feature',
            geometry: { type: 'Point', coordinates: [r.pickup.lng, r.pickup.lat] },
            properties: { label: `${r.rider?.name || 'Rider'} · ${STATUS[r.status][0]}` },
          })),
        });
        summary.textContent = `${drivers.length} driver${drivers.length === 1 ? '' : 's'} online · ${rides.items.length} active ride${rides.items.length === 1 ? '' : 's'} · updates every 5 seconds`;
        list.replaceChildren(
          h('h2', {}, 'Active rides'),
          ...(rides.items.length
            ? rides.items.map((r) => h('div', { class: 'ride-item' },
                h('div', {}, pill(r.status), ' ', h('a', { href: `#/rides/${r.id}` }, r.rider?.name || 'Rider')),
                h('div', { class: 'sub' }, `${r.pickup.address || 'Pickup'} → ${r.dropoff.address || 'Drop-off'}`),
                h('div', { class: 'sub' }, r.driver ? `Driver: ${r.driver.name || ''} (${r.driver.vehicle?.plate || ''})` : `Requested ${when(r.requestedAt)}`)))
            : [h('div', { class: 'sub' }, 'No rides right now.')]));
        if (fit && drivers.length) {
          const b = new maplibregl.LngLatBounds();
          drivers.forEach((d) => b.extend([d.location.lng, d.location.lat]));
          waiting.forEach((r) => b.extend([r.pickup.lng, r.pickup.lat]));
          map.fitBounds(b, { padding: 60, maxZoom: 15, duration: 0 });
        }
      }
    }, 0);
    return view;
  }

  // ---------------------------------------------------------------------------
  // Drivers
  // ---------------------------------------------------------------------------
  async function drivers() {
    const params = new URLSearchParams(location.hash.split('?')[1] || '');
    let status = params.get('status') ?? 'pending';
    let search = '';
    const msg = h('div', {});
    const body = h('div', {});
    const tabs = h('div', { class: 'tabs' });
    const searchBox = h('input', { type: 'search', placeholder: 'Name, phone or plate' });

    async function load() {
      const q = new URLSearchParams({ limit: '100' });
      if (status) q.set('status', status);
      if (search) q.set('search', search);
      const [list, stats] = await Promise.all([api('GET', `/v1/admin/drivers?${q}`), api('GET', '/v1/admin/stats')]);
      pendingCount = stats.driversPendingApproval;
      tabs.replaceChildren(...[['pending', `Waiting (${pendingCount})`], ['approved', 'Approved'], ['rejected', 'Rejected'], ['suspended', 'Suspended'], ['', 'All']]
        .map(([s, label]) => h('button', { class: status === s ? 'on' : '', onclick: () => { status = s; load(); } }, label)));
      body.replaceChildren(table(
        ['Driver', 'Car', 'Class', ['Rating', 'num'], 'Status', 'Applied', ''],
        list.items.map((d) => h('tr', {},
          h('td', {}, d.name || '—', h('div', { class: 'sub' }, phone(d.phone))),
          h('td', {}, `${d.vehicle.color} ${d.vehicle.make} ${d.vehicle.model}${d.vehicle.year ? ` (${d.vehicle.year})` : ''}`, h('div', { class: 'sub' }, `${d.vehicle.plate} · licence ${d.licenseNumber}`)),
          h('td', {}, d.vehicle.class),
          h('td', { class: 'num' }, d.rating ? `${Number(d.rating).toFixed(1)} (${d.ratingCount})` : '—'),
          h('td', {}, pill(d.status), d.isOnline ? h('div', { class: 'sub' }, 'Online now') : null, d.statusReason ? h('div', { class: 'sub' }, d.statusReason) : null),
          h('td', {}, when(d.createdAt)),
          h('td', {}, driverActions(d)))),
        status === 'pending' ? 'No drivers waiting for approval.' : 'No drivers here.'));
    }

    function driverActions(d) {
      const act = async (action, needsReason) => {
        let reason;
        if (needsReason) {
          reason = window.prompt(`Reason (the driver sees this):`, '');
          if (reason === null) return;
        } else if (action !== 'approve' && !window.confirm(`${action} ${d.name || 'this driver'}?`)) return;
        try {
          await api('POST', `/v1/admin/drivers/${d.userId}/${action}`, reason ? { reason } : {});
          msg.replaceChildren(notice(`${d.name || 'Driver'}: ${action === 'approve' ? 'approved' : action === 'reject' ? 'rejected' : 'suspended'}.`));
          await load();
        } catch (e) { msg.replaceChildren(notice(e.message, 'error')); }
      };
      const b = (label, cls, fn) => h('button', { class: `btn ${cls}`, onclick: fn }, label);
      return h('div', { class: 'btn-row' },
        d.status !== 'approved' ? b(d.status === 'suspended' ? 'Reinstate' : 'Approve', 'good', () => act('approve')) : null,
        d.status === 'pending' ? b('Reject', 'bad', () => act('reject', true)) : null,
        d.status === 'approved' ? b('Suspend', 'bad', () => act('suspend', true)) : null);
    }

    let t;
    searchBox.addEventListener('input', () => { clearTimeout(t); t = setTimeout(() => { search = searchBox.value.trim(); load(); }, 300); });
    await load();
    return h('div', {}, pageHead('Drivers'), msg, h('div', { class: 'toolbar' }, tabs, searchBox), body);
  }

  // ---------------------------------------------------------------------------
  // Rides
  // ---------------------------------------------------------------------------
  function rideTable(items) {
    return table(
      ['Requested', 'Rider', 'Driver', 'Trip', ['Fare', 'num'], 'Status'],
      items.map((r) => h('tr', { class: 'click', onclick: () => { location.hash = `#/rides/${r.id}`; } },
        h('td', {}, when(r.requestedAt)),
        h('td', {}, r.rider?.name || '—', h('div', { class: 'sub' }, phone(r.rider?.phone))),
        h('td', {}, r.driver?.name || '—', r.driver ? h('div', { class: 'sub' }, r.driver.vehicle?.plate || '') : null),
        h('td', {}, `${r.pickup.address || 'Pickup'} → ${r.dropoff.address || 'Drop-off'}`, h('div', { class: 'sub' }, `${(r.distanceM / 1000).toFixed(1)} km · ${r.vehicleClass}`)),
        h('td', { class: 'num' }, money(r.fare, r.currency)),
        h('td', {}, pill(r.status)))),
      'No rides yet.');
  }

  async function rides(id) {
    if (id) return rideDetail(id);
    let status = '';
    const body = h('div', {});
    const select = h('select', {},
      h('option', { value: '' }, 'All rides'),
      Object.entries(STATUS).filter(([k]) => !['pending', 'approved', 'rejected', 'suspended'].includes(k)).map(([k, [label]]) => h('option', { value: k }, label)));
    select.addEventListener('change', () => { status = select.value; load(); });
    async function load() {
      const list = await api('GET', `/v1/admin/rides?limit=100${status ? `&status=${status}` : ''}`);
      body.replaceChildren(rideTable(list.items));
    }
    await load();
    return h('div', {}, pageHead('Rides'), h('div', { class: 'toolbar' }, select), body);
  }

  const EVENT_LABELS = {
    requested: 'Rider requested the ride',
    offered: 'Offered to a driver',
    offer_declined: 'Driver declined',
    driver_assigned: 'Driver accepted',
    driver_arrived: 'Driver arrived at pickup',
    in_progress: 'Trip started',
    completed: 'Trip completed',
    cancelled_by_rider: 'Rider cancelled',
    driver_dropped: 'Driver cancelled, searching again',
    cancelled_rider_no_show: 'Driver reported rider no-show',
    no_drivers: 'No driver found',
  };

  async function rideDetail(id) {
    const d = await api('GET', `/v1/admin/rides/${id}`);
    const r = d.ride;
    const fact = (label, value) => [h('dt', {}, label), h('dd', {}, value || '—')];
    return h('div', {},
      pageHead('Ride', h('a', { class: 'btn', href: '#/rides' }, '← All rides')),
      h('div', { class: 'detail' },
        h('div', { class: 'card' },
          h('h2', {}, `${r.pickup.address || 'Pickup'} → ${r.dropoff.address || 'Drop-off'}`),
          h('dl', { class: 'facts' },
            fact('Status', pill(r.status)),
            fact('Fare', `${money(r.fare, r.currency)} · ${r.paymentMethod}`),
            fact('Distance', `${(r.distanceM / 1000).toFixed(1)} km, about ${Math.round(r.durationS / 60)} min`),
            fact('Class', r.vehicleClass),
            fact('Rider', r.rider ? `${r.rider.name || '—'} · ${phone(r.rider.phone)}` : '—'),
            fact('Driver', r.driver ? `${r.driver.name || '—'} · ${phone(r.driver.phone)}` : '—'),
            fact('Car', r.driver?.vehicle ? `${r.driver.vehicle.color} ${r.driver.vehicle.make} ${r.driver.vehicle.model} · ${r.driver.vehicle.plate}` : '—'),
            fact('Payment', d.payment ? `${money(d.payment.amount, d.payment.currency)} ${d.payment.status} · commission ${money(d.payment.commission, d.payment.currency)}` : '—'),
            r.cancelledBy ? fact('Cancelled by', `${r.cancelledBy}${r.cancelReason ? ` (${r.cancelReason})` : ''}`) : null)),
        h('div', { class: 'card' },
          h('h2', {}, 'What happened'),
          h('ul', { class: 'timeline' }, d.events.map((e) => h('li', {}, h('time', {}, clock(e.created_at)), h('span', {}, EVENT_LABELS[e.type] || e.type)))),
          d.offers.length ? h('div', { class: 'sub', style: 'margin-top:10px' }, `${d.offers.length} driver${d.offers.length === 1 ? '' : 's'} asked: ${d.offers.map((o) => o.status).join(', ')}`) : null)));
  }

  // ---------------------------------------------------------------------------
  // Users
  // ---------------------------------------------------------------------------
  async function users() {
    let search = '';
    const msg = h('div', {});
    const body = h('div', {});
    const box = h('input', { type: 'search', placeholder: 'Name or phone' });
    async function load() {
      const list = await api('GET', `/v1/admin/users?limit=100${search ? `&search=${encodeURIComponent(search)}` : ''}`);
      body.replaceChildren(table(
        ['User', 'Joined', ['Rides', 'num'], ['Rating', 'num'], 'Driver', 'Account', ''],
        list.items.map((u) => h('tr', {},
          h('td', {}, u.name || '—', u.isAdmin ? h('span', { class: 'pill info', style: 'margin-left:6px' }, 'Admin') : null, h('div', { class: 'sub' }, phone(u.phone))),
          h('td', {}, when(u.createdAt)),
          h('td', { class: 'num' }, u.ridesAsRider, u.tripsAsDriver ? h('div', { class: 'sub' }, `${u.tripsAsDriver} as driver`) : null),
          h('td', { class: 'num' }, u.rating ? Number(u.rating).toFixed(1) : '—'),
          h('td', {}, u.driverStatus ? pill(u.driverStatus) : '—'),
          h('td', {}, u.isBlocked ? h('span', { class: 'pill bad' }, 'Blocked') : h('span', { class: 'pill good' }, 'Active')),
          h('td', {}, u.id === session.user.id ? null : h('button', {
            class: `btn ${u.isBlocked ? 'good' : 'bad'}`,
            onclick: async () => {
              const action = u.isBlocked ? 'unblock' : 'block';
              if (!window.confirm(u.isBlocked ? `Unblock ${u.name || phone(u.phone)}?` : `Block ${u.name || phone(u.phone)}? They'll be signed out and can't use the apps.`)) return;
              try {
                await api('POST', `/v1/admin/users/${u.id}/${action}`, {});
                msg.replaceChildren(notice(`${u.name || phone(u.phone)} ${action}ed.`));
                await load();
              } catch (e) { msg.replaceChildren(notice(e.message, 'error')); }
            },
          }, u.isBlocked ? 'Unblock' : 'Block')))),
        'No users found.'));
    }
    let t;
    box.addEventListener('input', () => { clearTimeout(t); t = setTimeout(() => { search = box.value.trim(); load(); }, 300); });
    await load();
    return h('div', {}, pageHead('Users'), msg, h('div', { class: 'toolbar' }, box), body);
  }

  // ---------------------------------------------------------------------------
  // Prices
  // ---------------------------------------------------------------------------
  /** Same formula as the server (services/pricing.ts) */
  function fareFor(c, km, minutes) {
    const trip = c.base_fare + c.per_km * km + c.per_minute * minutes;
    return Math.ceil((Math.max(trip * c.surge_multiplier, c.minimum_fare) + c.booking_fee) / 100) * 100;
  }

  async function prices() {
    const configs = await api('GET', '/v1/admin/fare-configs');
    const msg = h('div', {});
    const FIELDS = [['base_fare', 'Base fare'], ['per_km', 'Per km'], ['per_minute', 'Per minute'], ['minimum_fare', 'Minimum fare'], ['booking_fee', 'Booking fee']];
    const cards = configs.map((c) => {
      const inputs = {};
      const example = h('div', { class: 'example' });
      const read = () => ({
        ...c,
        ...Object.fromEntries(FIELDS.map(([k]) => [k, Math.round(parseFloat(inputs[k].value || '0') * 100)])),
        surge_multiplier: parseFloat(inputs.surge.value || '1'),
      });
      const showExample = () => {
        const x = read();
        example.replaceChildren('Example 5 km, 12 min: ', h('strong', {}, money(fareFor(x, 5, 12))), ' · 10 km, 20 min: ', h('strong', {}, money(fareFor(x, 10, 20))));
      };
      const numberInput = (value, step, min, max) => {
        const i = h('input', { type: 'number', step, min, max, value });
        i.addEventListener('input', showExample);
        return i;
      };
      FIELDS.forEach(([k]) => { inputs[k] = numberInput((c[k] / 100).toFixed(2), '0.5', '0'); });
      inputs.surge = numberInput(Number(c.surge_multiplier).toFixed(2), '0.1', '1', '5');
      const active = h('input', { type: 'checkbox', checked: c.is_active });
      const save = h('button', { class: 'btn primary' }, 'Save');
      save.addEventListener('click', async () => {
        const x = read();
        save.disabled = true;
        try {
          await api('PUT', `/v1/admin/fare-configs/${c.vehicle_class}`, {
            displayName: c.display_name, seats: c.seats, baseFare: x.base_fare, perKm: x.per_km, perMinute: x.per_minute,
            minimumFare: x.minimum_fare, bookingFee: x.booking_fee, surgeMultiplier: x.surge_multiplier, sortOrder: c.sort_order, isActive: active.checked,
          });
          msg.replaceChildren(notice(`${c.display_name} prices saved. New requests use them straight away.`));
        } catch (e) { msg.replaceChildren(notice(e.message, 'error')); } finally { save.disabled = false; }
      });
      showExample();
      return h('div', { class: 'card' },
        h('h2', {}, `${c.display_name} `, h('span', { class: 'sub' }, `${c.seats} seats`)),
        FIELDS.map(([k, label]) => h('label', {}, `${label} (P)`, inputs[k])),
        h('label', {}, 'Busy-time multiplier', inputs.surge),
        h('label', {}, 'Offered to riders', active),
        example,
        h('div', { style: 'margin-top:12px' }, save));
    });
    return h('div', {},
      pageHead('Prices'),
      h('p', { class: 'sub' }, 'Fare = base + per km + per minute, times the busy-time multiplier, at least the minimum, plus the booking fee. Rounded up to a whole pula.'),
      msg,
      h('div', { class: 'price-grid' }, cards));
  }

  render();
})();
