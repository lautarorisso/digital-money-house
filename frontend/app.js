// Digital Money House: plain JavaScript over the API gateway. Hash routes: #inicio, #actividad, #ingresar,
// #transferir, #tarjetas, #compras, #perfil and #pagar/<payment id> (where a store sends its buyers).

const API = (window.DMH_CONFIG && window.DMH_CONFIG.apiBase) || '';
const ROLE_KEY = 'dmh.role';
const sessionKey = (role) => `dmh.session.${role}`;
const DEMO_KEY = 'dmh.demo';
const TOPUP_KEY = 'dmh.topupFor';
const VIEWS = ['inicio', 'actividad', 'ingresar', 'transferir', 'tarjetas', 'compras', 'perfil'];

const $ = (selector, root = document) => root.querySelector(selector);

const state = {
  role: 'CUSTOMER', // CUSTOMER: a throwaway wallet per visitor; ADMIN: the store's wallet, where sales arrive
  user: null,
  account: null,
};

// Storage --------------------------------------------------------------------

const store = {
  get(key) {
    try {
      return JSON.parse(localStorage.getItem(key));
    } catch {
      return null;
    }
  },
  set(key, value) {
    try {
      localStorage.setItem(key, JSON.stringify(value));
    } catch {
      /* private mode: the session lasts until the tab closes */
    }
  },
  remove(key) {
    try {
      localStorage.removeItem(key);
    } catch {
      /* nothing stored */
    }
  },
};

// Formatting ----------------------------------------------------------------

const money = new Intl.NumberFormat('es-AR', { style: 'currency', currency: 'ARS' });
const plain = new Intl.NumberFormat('es-AR', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const day = new Intl.DateTimeFormat('es-AR', { day: 'numeric' });
const month = new Intl.DateTimeFormat('es-AR', { month: 'short' });
const dateTime = new Intl.DateTimeFormat('es-AR', { dateStyle: 'medium', timeStyle: 'short', hourCycle: 'h23' });
const clock = new Intl.DateTimeFormat('es-AR', { timeStyle: 'short', hourCycle: 'h23' });

const formatMoney = (value) => money.format(Number(value ?? 0));

function escapeHtml(value) {
  return String(value ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
}

function balanceHtml(value) {
  const [whole, cents] = plain.format(Number(value ?? 0)).split(',');
  return `<span class="currency">$</span>${whole}<span class="cents">,${cents}</span>`;
}

// The API writes some descriptions in English; show them in Spanish.
function describe(text) {
  return String(text ?? '')
    .replace(/^Card deposit$/, 'Ingreso desde tarjeta')
    .replace(/^Transfer to (.+)$/, 'Transferencia a $1')
    .replace(/^Transfer from (.+)$/, 'Transferencia de $1');
}

// Errors --------------------------------------------------------------------

const KNOWN_ERRORS = [
  [/Invalid credentials/, 'El email o la contraseña no coinciden.'],
  [/User not found/, 'No hay una cuenta con ese email.'],
  [/Email is already registered/, 'Ya hay una cuenta con ese email.'],
  [/Insufficient funds/, 'No tenés saldo suficiente.'],
  [/Invalid destination/, 'No encontramos una cuenta con ese CVU o alias.'],
  [/Cannot transfer to the same account/, 'No podés transferirte a tu propia cuenta.'],
  [/Alias is already registered/, 'Ese alias ya lo usa otra cuenta.'],
  [/A card with this number already exists|Card is already associated/, 'Esa tarjeta ya está cargada en una cuenta.'],
  [/Card number must contain/, 'El número de tarjeta tiene que tener entre 12 y 19 dígitos.'],
  [/Amount must not exceed 999999.99/, 'Podés ingresar hasta $\u00a0999.999,99 por vez.'],
  [/Amount exceeds/, 'El monto supera el límite de la cuenta.'],
  [/Merchant accounts only send money as refunds/, 'La cuenta de la tienda no transfiere: su saldo respalda los reembolsos.'],
  [/merchant account's alias cannot change/, 'El alias de la tienda no se puede cambiar: así la encuentran los pagos.'],
  [/merchant cannot pay itself/, 'La tienda no puede pagarse a sí misma. Pasá a Cliente para pagar.'],
  [/Demo accounts cannot change/, 'Las cuentas de la demo no pueden cambiar su email.'],
  [/can no longer be paid|can no longer be rejected/, 'Este pago ya no está pendiente.'],
  [/Payment not found/, 'No encontramos ese pago. Puede que el link no sea tuyo.'],
  [/Invalid or expired refresh token/, 'Tu sesión venció. Volvé a entrar.'],
  [/Phone format is invalid/, 'El teléfono no tiene un formato válido.'],
  [/DNI/, 'Revisá el DNI: hasta 8 dígitos.'],
  [/Password must be/, 'La contraseña tiene que tener entre 8 y 64 caracteres.'],
];

const ERRORS_BY_STATUS = {
  400: 'Revisá los datos: algo no es válido.',
  401: 'Tu sesión venció. Volvé a entrar.',
  403: 'No tenés permiso para hacer esto.',
  404: 'No encontramos lo que buscabas.',
  409: 'No se pudo: el estado cambió. Actualizá y probá de nuevo.',
  429: 'Hiciste muchos pedidos seguidos. Esperá un minuto y probá de nuevo.',
  410: 'No tenés saldo suficiente.',
  503: 'El servicio no está disponible. Probá en un momento.',
};

class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

function spanish(status, message) {
  for (const [pattern, text] of KNOWN_ERRORS) {
    if (pattern.test(message ?? '')) return text;
  }
  return ERRORS_BY_STATUS[status] ?? 'Algo salió mal. Probá de nuevo.';
}

// API -----------------------------------------------------------------------

async function request(method, path, { body, token, query } = {}) {
  const url = new URL(API + path, location.origin);
  Object.entries(query ?? {}).forEach(([k, v]) => {
    if (v !== undefined && v !== null && v !== '') url.searchParams.set(k, v);
  });
  const headers = { Accept: 'application/json' };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (token) headers.Authorization = `Bearer ${token}`;
  let response;
  try {
    response = await fetch(url, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  } catch {
    throw new ApiError(0, 'No pudimos conectarnos. Revisá tu conexión.');
  }
  const text = await response.text();
  const data = text ? safeJson(text) : null;
  if (!response.ok) {
    const raw = data?.message ?? data?.detail ?? data?.error ?? '';
    throw new ApiError(response.status, spanish(response.status, raw));
  }
  return data;
}

function safeJson(text) {
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

/*
 * Each role has its own session, and every asynchronous step names the role it works for. A response that arrives
 * after the visitor switched roles is stored in the slot of the role that asked for it, and never touches what is on
 * screen for the other role.
 */
const sessions = { CUSTOMER: null, ADMIN: null };
const refreshing = {};

function refreshSession(role) {
  const session = sessions[role];
  if (!session?.refreshToken) return Promise.reject(new ApiError(401, ERRORS_BY_STATUS[401]));
  refreshing[role] ??= request('POST', '/users-service/auth/refresh', { token: session.refreshToken })
    .then((tokens) => saveSession(tokens, role))
    .finally(() => (refreshing[role] = null));
  return refreshing[role];
}

/** When a role's session cannot be renewed: start that role over, unless its wallet is already being prepared. */
async function recover(role, error) {
  forgetSession(role);
  if (preparing[role]) throw error;
  await ensureWallet(role);
}

/** Authenticated call as `options.role` (default: the role on screen); renews the token before it expires. */
async function api(method, path, options = {}) {
  const role = options.role ?? state.role;
  if (!sessions[role]) throw new ApiError(401, ERRORS_BY_STATUS[401]);
  if (Date.now() > sessions[role].expiresAt - 20_000) {
    await refreshSession(role).catch((e) => recover(role, e));
  }
  try {
    return await request(method, path, { ...options, token: sessions[role]?.accessToken });
  } catch (error) {
    if (error.status !== 401 || !sessions[role]) throw error;
    await refreshSession(role).catch((e) => recover(role, e));
    return request(method, path, { ...options, token: sessions[role]?.accessToken });
  }
}

function saveSession(tokens, role) {
  sessions[role] = {
    accessToken: tokens.accessToken,
    refreshToken: tokens.refreshToken,
    expiresAt: Date.now() + (tokens.expiresIn ?? 300) * 1000,
  };
  store.set(sessionKey(role), sessions[role]);
  return sessions[role];
}

function forgetSession(role) {
  sessions[role] = null;
  store.remove(sessionKey(role));
  if (role === state.role) {
    state.user = null;
    state.account = null;
  }
}

// Toast ---------------------------------------------------------------------

let toastTimer;
function notify(message, tone = 'info') {
  const toast = $('#toast');
  toast.textContent = message;
  toast.className = `toast ${tone === 'error' ? 'error' : ''}`;
  toast.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => (toast.hidden = true), tone === 'error' ? 6000 : 3500);
}

const fail = (error) => notify(error.message, 'error');

// Session -------------------------------------------------------------------

async function login(email, password, role) {
  saveSession(await request('POST', '/users-service/auth/login', { body: { email, password } }), role);
  return loadMe(role);
}

/** Loads a role's user and account; shows them only if that role is still the one on screen. */
async function loadMe(role) {
  const [user, account] = await Promise.all([
    api('GET', '/users-service/users/me', { role }),
    api('GET', '/accounts-service/accounts/me', { role }),
  ]);
  if (role === state.role) {
    state.user = user;
    state.account = account;
    renderChrome();
  }
  return account;
}

async function refreshAccount() {
  const role = state.role;
  const account = await api('GET', '/accounts-service/accounts/me', { role });
  if (role === state.role) {
    state.account = account;
    renderBalance();
  }
}

function randomDigits(length) {
  const values = crypto.getRandomValues(new Uint8Array(length));
  return Array.from(values, (v) => v % 10).join('').replace(/^0/, '4');
}

/** A throwaway wallet: registers a visitor, signs in, adds a card and loads $250.000 from it. Deleted every 6 h. */
async function createDemoWallet() {
  const role = 'CUSTOMER';
  const id = randomDigits(8);
  const email = `visitante.${id}@demo.dmh`;
  const password = `Demo-${randomDigits(6)}-${randomDigits(4)}`;
  await request('POST', '/users-service/users/register', {
    body: { nombre: 'Visitante', apellido: `Demo ${id.slice(-4)}`, dni: Number(id), email, password },
  });
  store.set(DEMO_KEY, { email, password });
  const account = await login(email, password, role);
  const card = await api('POST', `/accounts-service/accounts/${account.id}/cards`, {
    role, body: { cardNumber: testCardNumber('450799'), type: 'DEBIT' },
  });
  await api('POST', `/accounts-service/accounts/${account.id}/deposits`, {
    role, body: { cardId: card.id, amount: 250000 },
  });
  await loadMe(role);
}

/**
 * Every visitor gets a wallet without signing in: the saved session if it still works, else the same demo
 * credentials again, else (after the 6-hour reset deleted it) a brand-new wallet. Admin is the store's wallet.
 * One preparation per role, so switching roles mid-way never mixes them.
 */
const preparing = {};
function ensureWallet(role = state.role) {
  preparing[role] ??= (async () => {
    if (sessions[role]) {
      try {
        await loadMe(role);
        return;
      } catch {
        forgetSession(role);
      }
    }
    if (role === 'ADMIN') {
      saveSession(await request('POST', '/users-service/auth/demo-admin'), role);
      await loadMe(role);
      return;
    }
    const demo = store.get(DEMO_KEY);
    if (demo) {
      try {
        await login(demo.email, demo.password, role);
        return;
      } catch {
        forgetSession(role);
        store.remove(DEMO_KEY);
      }
    }
    await createDemoWallet();
  })().finally(() => (preparing[role] = null));
  return preparing[role];
}

async function switchRole(role) {
  if (role === state.role) return;
  state.role = role;
  store.set(ROLE_KEY, role);
  state.user = null;
  state.account = null;
  renderRole();
  if (location.hash.startsWith('#pagar/') && role === 'ADMIN') location.hash = '#inicio';
  else await route();
}

function renderRole() {
  const admin = state.role === 'ADMIN';
  document.querySelectorAll('.seg[data-role]').forEach((button) =>
    button.setAttribute('aria-pressed', String(button.dataset.role === state.role)));
  $('#tab-sales').textContent = admin ? 'Ventas' : 'Compras';
  // The store's balance backs its refunds: it receives money and pays refunds, but does not transfer.
  document.querySelectorAll('a[href="#transferir"]').forEach((link) => (link.hidden = admin));
  $('#alias-form').hidden = admin;
  $('#sales-title').textContent = admin ? 'Ventas' : 'Compras';
  $('#sales-hint').textContent = admin
    ? 'Lo que cobró la Tienda con la billetera. Si la tienda reembolsa una venta, el dinero vuelve al comprador.'
    : 'Lo que pagaste en comercios con tu billetera. Si te reembolsan, el dinero vuelve a tu saldo.';
  $('#recent-sales-title').textContent = admin ? 'Ventas recientes' : 'Compras recientes';
  $('#recent-sales-link').textContent = admin ? 'Ver ventas' : 'Ver compras';
  $('#demo-note').textContent = admin
    ? 'Es la cuenta de la Tienda: acá entra lo que cobran las ventas y de acá salen los reembolsos. La comparten todos los que prueban la demo.'
    : 'Es una billetera de prueba: el saldo es ficticio y todo se borra cada 6 horas. Después te damos una nueva, otra vez con $\u00a0250.000.';
}

function showPrepareError(error) {
  showPanel('preparando');
  $('#preparing-text').textContent = `No pudimos preparar tu billetera. ${error.message}`;
  $('#retry').hidden = false;
}

// Chrome --------------------------------------------------------------------

function renderChrome() {
  const signedIn = Boolean(sessions[state.role] && state.account);
  $('#who-name').hidden = !signedIn;
  $('#tabs').hidden = !signedIn;
  if (signedIn) {
    $('#who-name').textContent = `${state.user?.nombre ?? ''} ${state.user?.apellido ?? ''}`.trim();
    renderBalance();
  }
}

function renderBalance() {
  if (!state.account) return;
  $('#balance').innerHTML = balanceHtml(state.account.balance);
  $('#alias').textContent = state.account.alias;
  $('#cvu').textContent = state.account.cvu;
}

function showPanel(name) {
  const inShell = VIEWS.includes(name);
  $('#shell').hidden = !inShell;
  document.querySelectorAll('[data-panel]').forEach((panel) => {
    panel.hidden = panel.dataset.panel !== name;
  });
  document.querySelectorAll('#tabs a').forEach((tab) => {
    if (tab.dataset.view === name) tab.setAttribute('aria-current', 'page');
    else tab.removeAttribute('aria-current');
  });
}

// Router --------------------------------------------------------------------

async function route() {
  const hash = location.hash.replace(/^#/, '');
  const payment = hash.match(/^pagar\/([0-9a-f-]{36})$/i);
  if (payment && state.role === 'ADMIN') {
    await switchRole('CUSTOMER'); // a store does not pay itself: buyers are customers
    return;
  }
  const role = state.role;
  if (!sessions[role] || !state.account) {
    showPanel('preparando');
    $('#preparing-text').textContent = state.role === 'ADMIN'
      ? 'Entrando a la billetera de la tienda…'
      : 'Preparando tu billetera de prueba…';
    try {
      await ensureWallet(role);
    } catch (error) {
      if (role === state.role) showPrepareError(error);
      return;
    }
    if (role !== state.role) return; // the visitor switched roles meanwhile: that route takes over
  }
  if (payment) {
    showPanel('pagar');
    return showCheckout(payment[1]);
  }
  const view = VIEWS.includes(hash) ? hash : 'inicio';
  showPanel(view);
  $('#main').focus({ preventScroll: true });
  const loaders = {
    inicio: loadHome,
    actividad: loadActivity,
    ingresar: loadDeposit,
    transferir: loadTransfer,
    tarjetas: loadCards,
    compras: () => loadPurchases('#purchases', 50),
    perfil: loadProfile,
  };
  try {
    await loaders[view]();
  } catch (error) {
    fail(error);
  }
}

// Home and activity ----------------------------------------------------------

function ledgerHtml(items, emptyText) {
  if (!items.length) return `<li class="empty">${emptyText}</li>`;
  return items.map((t) => {
    const when = new Date(t.transactionDate);
    const incoming = Number(t.amount) > 0;
    return `
      <li>
        <time datetime="${escapeHtml(t.transactionDate)}"><strong>${day.format(when)}</strong>${month.format(when)}</time>
        <span class="what">${escapeHtml(describe(t.description))}<small>${clock.format(when)}</small></span>
        <span class="money ${incoming ? 'in' : ''}">${incoming ? '+' : '−'} ${formatMoney(Math.abs(Number(t.amount)))}</span>
        <span class="after">${t.balanceAfter == null ? '' : formatMoney(t.balanceAfter)}</span>
      </li>`;
  }).join('');
}

async function loadHome() {
  await refreshAccount();
  const recent = await api('GET', `/accounts-service/accounts/${state.account.id}/transactions`);
  $('#recent').innerHTML = ledgerHtml(recent, 'Todavía no hay movimientos. Empezá ingresando dinero desde una tarjeta.');
  await loadPurchases('#recent-purchases', 2);
}

function isoDate(date) {
  return date.toISOString().slice(0, 10);
}

async function loadActivity() {
  const form = $('#filters');
  const type = form.type.value;
  const period = form.period.value;
  const query = { type };
  if (period !== '') {
    const from = new Date();
    from.setDate(from.getDate() - Number(period));
    query.from = isoDate(from);
    query.to = isoDate(new Date());
  }
  const list = $('#activity');
  list.innerHTML = '<li class="empty">Cargando…</li>';
  const items = await api('GET', `/accounts-service/accounts/${state.account.id}/activity`, { query });
  list.innerHTML = ledgerHtml(items, 'No hay movimientos con esos filtros.');
}

// Money in and out ------------------------------------------------------------

async function loadDeposit() {
  const cards = await api('GET', `/accounts-service/cards/accounts/${state.account.id}/cards`);
  const box = $('#deposit-cards');
  const legend = '<legend>Desde qué tarjeta</legend>';
  box.innerHTML = cards.length
    ? legend + cards.map((c, i) => `
        <label><input type="radio" name="cardId" value="${c.id}" ${i === 0 ? 'checked' : ''} required />
          ${escapeHtml(c.brand ?? 'Tarjeta')} ${c.type === 'CREDIT' ? 'crédito' : 'débito'} terminada en ${escapeHtml(c.lastDigits ?? '')}
          <small>${escapeHtml(c.bank ?? '')}</small></label>`).join('')
    : `${legend}<p class="hint">No tenés tarjetas. <a href="#tarjetas">Agregá una</a> para ingresar dinero.</p>`;
  $('#deposit button[type=submit]').disabled = !cards.length;
}

async function deposit(form) {
  const data = new FormData(form);
  const amount = Number(data.get('amount'));
  await api('POST', `/accounts-service/accounts/${state.account.id}/deposits`, {
    body: { cardId: Number(data.get('cardId')), amount },
  });
  form.reset();
  await refreshAccount();
  notify(`Ingresaste ${formatMoney(amount)}.`);
  const pending = store.get(TOPUP_KEY);
  if (pending) {
    store.remove(TOPUP_KEY);
    location.hash = pending;
  }
}

async function loadTransfer() {
  const recipients = await api('GET', `/accounts-service/accounts/${state.account.id}/transferences`);
  $('#recipients').innerHTML = recipients.map((r) =>
    `<button type="button" data-destination="${escapeHtml(r.alias)}">${escapeHtml(r.alias)}</button>`).join('');
}

async function transfer(form) {
  const data = new FormData(form);
  const destination = String(data.get('destination')).trim();
  const amount = Number(data.get('amount'));
  if (!confirm(`¿Transferir ${formatMoney(amount)} a ${destination}?`)) return;
  await api('POST', `/accounts-service/accounts/${state.account.id}/transferences`, { body: { destination, amount } });
  form.reset();
  await refreshAccount();
  await loadTransfer();
  notify(`Transferiste ${formatMoney(amount)} a ${destination}.`);
}

// Cards -----------------------------------------------------------------------

/** Demo BINs, the same table as the API's CardIssuer: invented banks, only for trying the wallet out. */
const DEMO_BANKS = {
  450799: 'Banco Galicia',
  454631: 'Banco Santander',
  451761: 'Banco Nación',
  476520: 'BBVA',
  530107: 'Banco Macro',
  517562: 'Banco Ciudad',
  545454: 'Banco Patagonia',
  589562: 'Naranja X',
  589657: 'Banco Credicoop',
  377798: 'American Express',
};

function cardBrand(digits) {
  const n = (length) => Number(digits.slice(0, length));
  if (digits.startsWith('589562')) return 'Naranja';
  if (digits.startsWith('589657') || (digits.length >= 6 && n(6) >= 604201 && n(6) <= 604400)) return 'Cabal';
  if (/^3[47]/.test(digits)) return 'American Express';
  if (digits.startsWith('4')) return 'Visa';
  if ((digits.length >= 2 && n(2) >= 51 && n(2) <= 55) || (digits.length >= 4 && n(4) >= 2221 && n(4) <= 2720)) return 'Mastercard';
  if (digits.startsWith('50') || (digits.length >= 2 && n(2) >= 56 && n(2) <= 69)) return 'Maestro';
  return null;
}

/** Lengths each network issues; unknown networks get the API's range. The API accepts up to 19 digits. */
const CARD_LENGTHS = {
  Visa: [13, 16, 19],
  Mastercard: [16],
  'American Express': [15],
  Naranja: [16],
  Cabal: [16],
  Maestro: [12, 13, 14, 15, 16, 17, 18, 19],
};
const MAX_CARD_DIGITS = 19;
const cardLengths = (brand) => CARD_LENGTHS[brand] ?? [12, 13, 14, 15, 16, 17, 18, 19];

/** Why a number cannot be submitted, or '' if it can: a length the network issues, and the Luhn check. */
function cardProblem(digits) {
  const brand = cardBrand(digits);
  const lengths = cardLengths(brand);
  if (!lengths.includes(digits.length)) {
    const list = lengths.length > 3 ? `entre ${lengths[0]} y ${lengths[lengths.length - 1]}` : lengths.join(', ').replace(/, (\d+)$/, ' o $1');
    return `${brand ? `Una tarjeta ${brand}` : 'Una tarjeta'} tiene ${list} dígitos; este número tiene ${digits.length}.`;
  }
  return luhnValid(digits) ? '' : 'El número no es válido: revisá los dígitos.';
}

/** Groups like the card itself: 4-4-4-4, or 4-6-5 for American Express. */
function formatCardNumber(digits) {
  const groups = cardBrand(digits) === 'American Express' ? [4, 6, 5] : [4, 4, 4, 4, 3];
  const parts = [];
  let i = 0;
  for (const size of groups) {
    if (i >= digits.length) break;
    parts.push(digits.slice(i, i + size));
    i += size;
  }
  if (i < digits.length) parts.push(digits.slice(i)); // never drop digits, even past the usual length
  return parts.join(' ');
}

function luhnValid(digits) {
  let sum = 0;
  for (let i = 0; i < digits.length; i += 1) {
    let d = Number(digits[digits.length - 1 - i]);
    if (i % 2 === 1) {
      d *= 2;
      if (d > 9) d -= 9;
    }
    sum += d;
  }
  return digits.length > 0 && sum % 10 === 0;
}

/** A number that passes the Luhn check, for trying the wallet out with one of the demo banks. */
function testCardNumber(bin) {
  const length = cardLengths(cardBrand(bin)).includes(16) ? 16 : cardLengths(cardBrand(bin))[0];
  let digits = bin + randomDigits(length - bin.length - 1);
  for (let check = 0; check < 10; check += 1) {
    if (luhnValid(digits + check)) return digits + check;
  }
  return digits + '0';
}

function describeCard(digits) {
  const brand = cardBrand(digits);
  const bank = digits.length >= 6 ? DEMO_BANKS[digits.slice(0, 6)] : null;
  if (!digits.length) return 'Escribí el número: detectamos la marca y el banco.';
  if (!brand) return 'No reconocemos la marca de esta tarjeta.';
  return [brand, bank ?? (digits.length >= 6 ? 'banco no reconocido' : null)].filter(Boolean).join(' · ');
}

function onCardInput(input) {
  // Only the API's own limit cuts digits; a wrong length is reported, not silently fixed.
  const digits = input.value.replace(/\D/g, '').slice(0, MAX_CARD_DIGITS);
  input.value = formatCardNumber(digits);
  $('#card-detected').textContent = describeCard(digits);
  input.setCustomValidity(cardProblem(digits));
}

async function loadCards() {
  const cards = await api('GET', `/accounts-service/cards/accounts/${state.account.id}/cards`);
  $('#cards').innerHTML = cards.length
    ? cards.map((c) => `
      <li>
        <span class="issuer">${escapeHtml(c.bank ?? 'Banco no reconocido')}</span>
        <span class="number">•••• ${escapeHtml(c.lastDigits ?? '')}</span>
        <span class="row">${escapeHtml(c.brand ?? 'Tarjeta')} ${c.type === 'CREDIT' ? 'crédito' : 'débito'}
          <button type="button" class="quiet danger" data-remove-card="${c.id}">Quitar</button></span>
      </li>`).join('')
    : '<li class="empty">Todavía no cargaste tarjetas.</li>';
}

async function addCard(form) {
  const data = new FormData(form);
  await api('POST', `/accounts-service/accounts/${state.account.id}/cards`, {
    body: { cardNumber: String(data.get('cardNumber')).replace(/\s+/g, ''), type: data.get('type') },
  });
  form.reset();
  $('#card-detected').textContent = describeCard('');
  await loadCards();
  notify('Agregaste la tarjeta.');
}

async function removeCard(cardId) {
  if (!confirm('¿Quitar esta tarjeta de tu billetera?')) return;
  await api('DELETE', `/accounts-service/cards/accounts/${state.account.id}/cards/${cardId}`);
  await loadCards();
  notify('Quitaste la tarjeta.');
}

// Purchases -------------------------------------------------------------------

const PURCHASE_STATE = {
  APPROVED: 'Pagada',
  REFUNDED: 'Reembolsada',
  REJECTED: 'Rechazada',
  EXPIRED: 'Vencida',
  PENDING: 'Pendiente',
};

function purchasesHtml(purchases, emptyText, asSeller = false) {
  if (!purchases.length) return `<li class="empty">${emptyText}</li>`;
  return purchases.map((p) => `
    <li class="purchase">
      <header>
        <h3>${asSeller ? 'Venta' : escapeHtml(p.merchantName)} · ${escapeHtml(p.description)}</h3>
        <span class="total">${formatMoney(p.amount)}</span>
      </header>
      <ul>${p.items.map((i) => `<li>${i.quantity} × ${escapeHtml(i.title)}</li>`).join('')}</ul>
      <footer>
        <span><span class="state ${p.status.toLowerCase()}">${PURCHASE_STATE[p.status] ?? p.status}</span>
          · ${dateTime.format(new Date(p.paidAt ?? p.createdAt))}</span>
        ${p.orderUrl ? `<a href="${escapeHtml(p.orderUrl)}">Ver el pedido en ${escapeHtml(p.merchantName)}</a>` : ''}
      </footer>
    </li>`).join('');
}

/** Customers see what they bought; the store's admin sees what it sold. */
async function loadPurchases(selector, limit) {
  const admin = state.role === 'ADMIN';
  const list = await api('GET', `/accounts-service/accounts/${state.account.id}/${admin ? 'sales' : 'purchases'}`);
  $(selector).innerHTML = purchasesHtml(list.slice(0, limit), admin
    ? 'Todavía no hay ventas. Comprá algo en la Tienda como cliente y pagalo con la billetera.'
    : 'Cuando pagues en la Tienda con tu billetera, tus compras aparecen acá.', admin);
}

// Profile -------------------------------------------------------------------

async function loadProfile() {
  state.user = await api('GET', '/users-service/users/me');
  const form = $('#profile');
  ['nombre', 'apellido', 'dni', 'telefono', 'email'].forEach((field) => {
    form[field].value = state.user[field] ?? '';
  });
  // The demo reset finds throwaway wallets by their email, so it stays fixed.
  form.email.readOnly = String(state.user.email).endsWith('@demo.dmh') || state.role === 'ADMIN';
  $('#alias-form').alias.value = state.account.alias;
}

async function saveProfile(form) {
  const data = Object.fromEntries(new FormData(form));
  const body = {};
  for (const [key, value] of Object.entries(data)) {
    const current = String(state.user[key] ?? '');
    if (String(value).trim() !== current) body[key] = key === 'dni' ? Number(value) : String(value).trim();
  }
  if (!Object.keys(body).length) return notify('No hay cambios para guardar.');
  state.user = await api('PATCH', `/users-service/users/${state.user.id}`, { body });
  renderChrome();
  notify('Guardaste tus datos.');
}

async function saveAlias(form) {
  const alias = String(new FormData(form).get('alias')).trim();
  state.account = await api('PATCH', `/accounts-service/accounts/${state.account.id}`, { body: { alias } });
  renderBalance();
  notify('Cambiaste tu alias.');
}

// Paying a store ---------------------------------------------------------------

function backToStore(payment, outcome) {
  if (!payment.returnUrl) return null;
  try {
    const url = new URL(payment.returnUrl);
    url.searchParams.set('payment', outcome);
    return url.toString();
  } catch {
    return null;
  }
}

async function showCheckout(id) {
  const box = $('#checkout');
  box.innerHTML = '<div class="receipt"><p class="note">Cargando el pago…</p></div>';
  let payment;
  try {
    [payment] = await Promise.all([api('GET', `/accounts-service/payments/${id}/checkout`), refreshAccount()]);
  } catch (error) {
    box.innerHTML = `<div class="receipt"><p class="problem">${escapeHtml(error.message)}</p><a href="#inicio">Ir a mi billetera</a></div>`;
    return;
  }
  renderCheckout(payment);
}

function renderCheckout(payment, problem = '') {
  const box = $('#checkout');
  const balance = Number(state.account.balance);
  const amount = Number(payment.amount);
  const lines = payment.items.map((i) => `
    <li><span>${i.quantity} × ${escapeHtml(i.title)}</span><span>${formatMoney(i.quantity * i.unitPrice)}</span></li>`).join('');
  let body;
  if (payment.status === 'PENDING') {
    const enough = balance >= amount;
    const deadline = payment.expiresAt ? new Date(payment.expiresAt) : null;
    const sameDay = deadline && deadline.toDateString() === new Date().toDateString();
    const expires = !deadline ? '' : sameDay
      ? `Podés pagarlo hasta las ${clock.format(deadline)}.`
      : `Podés pagarlo hasta el ${dateTime.format(deadline)}.`;
    body = `
      <p class="from">Desde <strong>${escapeHtml(state.account.alias)}</strong>: tenés ${formatMoney(balance)}${enough
        ? `, te quedan ${formatMoney(balance - amount)}.` : '.'}</p>
      ${problem ? `<p class="problem">${escapeHtml(problem)}</p>` : ''}
      <div class="actions">
        ${enough
          ? `<button type="button" class="primary" data-confirm="${payment.id}">Pagar ${formatMoney(amount)}</button>`
          : `<p class="problem">No te alcanza el saldo.</p><a class="button primary" href="#ingresar" data-topup>Ingresar dinero</a>`}
        <button type="button" class="quiet" data-reject="${payment.id}">Rechazar el pago</button>
      </div>
      <p class="note">${expires} Si lo rechazás, ${escapeHtml(payment.merchantName)} cancela el pedido.</p>`;
  } else {
    const outcomes = {
      APPROVED: ['Pagado. El dinero ya está en la cuenta de la tienda.', 'ok', 'approved'],
      REJECTED: ['Rechazaste este pago.', '', 'rejected'],
      EXPIRED: ['Este pago venció. Volvé a la tienda para generar otro.', '', null],
      REFUNDED: ['Este pago fue reembolsado a tu billetera.', '', null],
    };
    const [text, tone, outcome] = outcomes[payment.status] ?? [payment.status, '', null];
    const back = backToStore(payment, outcome ?? 'none');
    body = `
      <p class="outcome ${tone}">${text}</p>
      <div class="actions">
        ${back ? `<a class="button primary" href="${escapeHtml(back)}">Volver a ${escapeHtml(payment.merchantName)}</a>` : ''}
        <a class="button secondary" href="#inicio">Ir a mi billetera</a>
      </div>`;
  }
  box.innerHTML = `
    <article class="receipt">
      <p class="merchant">Pago a ${escapeHtml(payment.merchantName)}</p>
      <h1>${escapeHtml(payment.description)}</h1>
      <ul class="lines">${lines}</ul>
      <p class="sum"><span>Total</span><span>${formatMoney(amount)}</span></p>
      ${body}
    </article>`;
}

async function confirmPayment(id, button) {
  button.disabled = true;
  try {
    const payment = await api('POST', `/accounts-service/payments/${id}/confirm`, { body: { accountId: state.account.id } });
    await refreshAccount();
    renderCheckout(payment);
    const back = backToStore(payment, 'approved');
    if (back) setTimeout(() => location.assign(back), 2500);
  } catch (error) {
    button.disabled = false;
    const payment = await api('GET', `/accounts-service/payments/${id}/checkout`).catch(() => null);
    if (payment) renderCheckout(payment, error.message);
    else fail(error);
  }
}

async function rejectPayment(id, button) {
  if (!confirm('¿Rechazar el pago? La tienda va a cancelar el pedido.')) return;
  button.disabled = true;
  try {
    const payment = await api('POST', `/accounts-service/payments/${id}/reject`);
    renderCheckout(payment);
  } catch (error) {
    button.disabled = false;
    fail(error);
  }
}

// Events ------------------------------------------------------------------------

function busy(form, task) {
  const button = form.querySelector('button[type=submit]');
  if (button) button.disabled = true;
  return task().catch(fail).finally(() => {
    if (button) button.disabled = false;
  });
}

function bind() {
  window.addEventListener('hashchange', () => {
    rememberPlace();
    route();
  });

  $('#retry').addEventListener('click', () => {
    $('#retry').hidden = true;
    ensureWallet().then(route).catch(showPrepareError);
  });

  document.querySelectorAll('[data-copy]').forEach((button) => button.addEventListener('click', () => {
    const value = state.account?.[button.dataset.copy] ?? '';
    navigator.clipboard?.writeText(value).then(
      () => notify(`Copiaste tu ${button.dataset.copy === 'cvu' ? 'CVU' : 'alias'}.`),
      () => notify(value),
    );
  }));

  $('#filters').addEventListener('change', () => loadActivity().catch(fail));
  $('#deposit').addEventListener('submit', (e) => {
    e.preventDefault();
    busy(e.target, () => deposit(e.target));
  });
  $('#transfer').addEventListener('submit', (e) => {
    e.preventDefault();
    busy(e.target, () => transfer(e.target));
  });
  $('#recipients').addEventListener('click', (e) => {
    const button = e.target.closest('[data-destination]');
    if (button) $('#transfer').destination.value = button.dataset.destination;
  });
  $('#new-card').cardNumber.addEventListener('input', (e) => onCardInput(e.target));
  $('#test-card').addEventListener('click', () => {
    const bins = Object.keys(DEMO_BANKS);
    const input = $('#new-card').cardNumber;
    input.value = testCardNumber(bins[Math.floor(Math.random() * bins.length)]);
    onCardInput(input);
  });
  document.querySelectorAll('.seg[data-role]').forEach((button) =>
    button.addEventListener('click', () => switchRole(button.dataset.role).catch(fail)));
  $('#new-card').addEventListener('submit', (e) => {
    e.preventDefault();
    busy(e.target, () => addCard(e.target));
  });
  $('#cards').addEventListener('click', (e) => {
    const button = e.target.closest('[data-remove-card]');
    if (button) removeCard(Number(button.dataset.removeCard)).catch(fail);
  });
  $('#profile').addEventListener('submit', (e) => {
    e.preventDefault();
    busy(e.target, () => saveProfile(e.target));
  });
  $('#alias-form').addEventListener('submit', (e) => {
    e.preventDefault();
    busy(e.target, () => saveAlias(e.target));
  });

  $('#checkout').addEventListener('click', (e) => {
    const confirmButton = e.target.closest('[data-confirm]');
    if (confirmButton) confirmPayment(confirmButton.dataset.confirm, confirmButton);
    const rejectButton = e.target.closest('[data-reject]');
    if (rejectButton) rejectPayment(rejectButton.dataset.reject, rejectButton);
    // Topping up from the checkout comes back to it after the deposit.
    if (e.target.closest('[data-topup]')) store.set(TOPUP_KEY, location.hash);
  });
}

/** "Ir a la Tienda": opens the store in another tab. The address comes from config.js (MOSTRADOR_URL in compose). */
function renderStoreLink() {
  const url = window.DMH_CONFIG && window.DMH_CONFIG.mostradorUrl;
  const link = $('#store-link');
  if (!url) return;
  try {
    // ?resume=1 tells the store to reopen the page the visitor left there.
    const target = new URL(url);
    target.searchParams.set('resume', '1');
    link.href = target.href;
  } catch {
    link.href = url;
  }
  link.hidden = false;
}

// Moving between the wallet and the store happens in the same tab. Each app remembers where the visitor was, so
// coming back lands on that page and not on the start.
const PLACE_KEY = 'dmh.place';

function rememberPlace() {
  // A payment link is for one purchase: never reopen it later.
  if (!location.hash.startsWith('#pagar/')) store.set(PLACE_KEY, location.hash);
}

function resumePlace() {
  const params = new URLSearchParams(location.search);
  if (!params.has('resume')) return;
  params.delete('resume');
  const query = params.toString();
  const saved = store.get(PLACE_KEY);
  const hash = typeof saved === 'string' && /^#[a-z]*$/.test(saved) ? saved : location.hash;
  history.replaceState(null, '', location.pathname + (query ? `?${query}` : '') + hash);
}

function start() {
  bind();
  renderStoreLink();
  resumePlace();
  state.role = store.get(ROLE_KEY) === 'ADMIN' ? 'ADMIN' : 'CUSTOMER';
  sessions.CUSTOMER = store.get(sessionKey('CUSTOMER'));
  sessions.ADMIN = store.get(sessionKey('ADMIN'));
  renderRole();
  route();
}

start();
