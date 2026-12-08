// Digital Money House: plain JavaScript over the API gateway. Hash routes: #inicio, #actividad, #ingresar,
// #transferir, #tarjetas, #compras, #perfil and #pagar/<payment id> (where a store sends its buyers).

const API = (window.DMH_CONFIG && window.DMH_CONFIG.apiBase) || '';
const SESSION_KEY = 'dmh.session';
const DEMO_KEY = 'dmh.demo';
const AFTER_LOGIN_KEY = 'dmh.afterLogin';
const TOPUP_KEY = 'dmh.topupFor';
const VIEWS = ['inicio', 'actividad', 'ingresar', 'transferir', 'tarjetas', 'compras', 'perfil'];

const $ = (selector, root = document) => root.querySelector(selector);

const state = {
  session: null, // { accessToken, refreshToken, expiresAt }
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
  [/Amount exceeds/, 'El monto supera el límite de la cuenta.'],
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

let refreshing = null;
async function refreshSession() {
  if (!state.session?.refreshToken) throw new ApiError(401, ERRORS_BY_STATUS[401]);
  refreshing ??= request('POST', '/users-service/auth/refresh', { token: state.session.refreshToken })
    .then(saveSession)
    .finally(() => (refreshing = null));
  return refreshing;
}

/** Authenticated call: renews the access token before it expires, and once more if the API says it expired. */
async function api(method, path, options = {}) {
  if (!state.session) throw new ApiError(401, ERRORS_BY_STATUS[401]);
  if (Date.now() > state.session.expiresAt - 20_000) await refreshSession().catch(signOutQuietly);
  try {
    return await request(method, path, { ...options, token: state.session?.accessToken });
  } catch (error) {
    if (error.status !== 401 || !state.session) throw error;
    await refreshSession().catch((e) => {
      signOutQuietly();
      throw e;
    });
    return request(method, path, { ...options, token: state.session.accessToken });
  }
}

function saveSession(tokens) {
  state.session = {
    accessToken: tokens.accessToken,
    refreshToken: tokens.refreshToken,
    expiresAt: Date.now() + (tokens.expiresIn ?? 300) * 1000,
  };
  store.set(SESSION_KEY, state.session);
  return state.session;
}

function signOutQuietly() {
  state.session = null;
  state.user = null;
  state.account = null;
  store.remove(SESSION_KEY);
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

async function login(email, password) {
  saveSession(await request('POST', '/users-service/auth/login', { body: { email, password } }));
  await loadMe();
}

async function loadMe() {
  const [user, account] = await Promise.all([
    api('GET', '/users-service/users/me'),
    api('GET', '/accounts-service/accounts/me'),
  ]);
  state.user = user;
  state.account = account;
  renderChrome();
}

async function refreshAccount() {
  state.account = await api('GET', '/accounts-service/accounts/me');
  renderBalance();
}

async function logout() {
  const refreshToken = state.session?.refreshToken;
  signOutQuietly();
  if (refreshToken) request('POST', '/users-service/user/logout', { token: refreshToken }).catch(() => {});
  renderChrome();
  location.hash = '';
  route();
}

function randomDigits(length) {
  const values = crypto.getRandomValues(new Uint8Array(length));
  return Array.from(values, (v) => v % 10).join('').replace(/^0/, '4');
}

/** A throwaway wallet: registers a visitor, signs in, adds a card and loads $250.000 from it. */
async function createDemoWallet() {
  const id = randomDigits(8);
  const email = `visitante.${id}@demo.dmh`;
  const password = `Demo-${randomDigits(6)}-${randomDigits(4)}`;
  await request('POST', '/users-service/users/register', {
    body: { nombre: 'Visitante', apellido: `Demo ${id.slice(-4)}`, dni: Number(id), email, password },
  });
  store.set(DEMO_KEY, { email, password });
  await login(email, password);
  const card = await api('POST', `/accounts-service/accounts/${state.account.id}/cards`, {
    body: { cardNumber: `45${randomDigits(14)}`, type: 'DEBIT' },
  });
  await api('POST', `/accounts-service/accounts/${state.account.id}/deposits`, {
    body: { cardId: card.id, amount: 250000 },
  });
  await refreshAccount();
}

// Chrome --------------------------------------------------------------------

function renderChrome() {
  const signedIn = Boolean(state.session && state.account);
  $('#who').hidden = !signedIn;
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
  if (!state.session || !state.account) {
    if (payment) store.set(AFTER_LOGIN_KEY, location.hash);
    $('#pay-pending').hidden = !(payment || store.get(AFTER_LOGIN_KEY));
    showPanel('entrar');
    return;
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
    compras: () => loadPurchases('#purchases'),
    perfil: loadProfile,
  };
  try {
    await loaders[view]();
  } catch (error) {
    if (error.status === 401) return route();
    fail(error);
  }
}

/** After signing in, go back to the payment that sent the buyer here, if there was one. */
function afterSignIn() {
  $('#toast').hidden = true;
  const pending = store.get(AFTER_LOGIN_KEY);
  store.remove(AFTER_LOGIN_KEY);
  if (pending && location.hash !== pending) location.hash = pending;
  else route();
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
  const [recent, purchases] = await Promise.all([
    api('GET', `/accounts-service/accounts/${state.account.id}/transactions`),
    api('GET', `/accounts-service/accounts/${state.account.id}/purchases`),
  ]);
  $('#recent').innerHTML = ledgerHtml(recent, 'Todavía no hay movimientos. Empezá ingresando dinero desde una tarjeta.');
  $('#recent-purchases').innerHTML = purchasesHtml(purchases.slice(0, 2),
    'Cuando pagues en Mostrador con tu billetera, tus compras aparecen acá.');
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
          ${c.type === 'CREDIT' ? 'Crédito' : 'Débito'} terminada en ${escapeHtml(c.lastDigits ?? '')}</label>`).join('')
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

async function loadCards() {
  const cards = await api('GET', `/accounts-service/cards/accounts/${state.account.id}/cards`);
  $('#cards').innerHTML = cards.length
    ? cards.map((c) => `
      <li>
        <span class="number">•••• ${escapeHtml(c.lastDigits ?? '')}</span>
        <span class="row">${c.type === 'CREDIT' ? 'Crédito' : 'Débito'}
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

function purchasesHtml(purchases, emptyText) {
  if (!purchases.length) return `<li class="empty">${emptyText}</li>`;
  return purchases.map((p) => `
    <li class="purchase">
      <header>
        <h3>${escapeHtml(p.merchantName)} · ${escapeHtml(p.description)}</h3>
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

async function loadPurchases(selector) {
  const purchases = await api('GET', `/accounts-service/accounts/${state.account.id}/purchases`);
  $(selector).innerHTML = purchasesHtml(purchases, 'Todavía no compraste en comercios con tu billetera.');
}

// Profile -------------------------------------------------------------------

async function loadProfile() {
  state.user = await api('GET', '/users-service/users/me');
  const form = $('#profile');
  ['nombre', 'apellido', 'dni', 'telefono', 'email'].forEach((field) => {
    form[field].value = state.user[field] ?? '';
  });
  $('#alias-form').alias.value = state.account.alias;
  const demo = store.get(DEMO_KEY);
  const box = $('#demo-creds');
  box.hidden = !(demo && demo.email === state.user.email);
  if (!box.hidden) {
    box.innerHTML = `<p>Es una billetera de prueba. Para volver a entrar usá:</p>
      <p>Email <code>${escapeHtml(demo.email)}</code><br />Contraseña <code>${escapeHtml(demo.password)}</code></p>`;
  }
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
  window.addEventListener('hashchange', route);

  const tabs = { login: $('#tab-login'), register: $('#tab-register') };
  const pick = (name) => {
    Object.entries(tabs).forEach(([key, tab]) => {
      tab.setAttribute('aria-selected', String(key === name));
      $(`#${key}`).hidden = key !== name;
    });
  };
  tabs.login.addEventListener('click', () => pick('login'));
  tabs.register.addEventListener('click', () => pick('register'));

  $('#login').addEventListener('submit', (e) => {
    e.preventDefault();
    const form = e.target;
    busy(form, async () => {
      await login(form.email.value.trim(), form.password.value);
      form.reset();
      afterSignIn();
    });
  });

  $('#register').addEventListener('submit', (e) => {
    e.preventDefault();
    const form = e.target;
    busy(form, async () => {
      const data = Object.fromEntries(new FormData(form));
      await request('POST', '/users-service/users/register', {
        body: { ...data, dni: Number(data.dni), telefono: data.telefono || null, email: data.email.trim() },
      });
      await login(data.email.trim(), data.password);
      form.reset();
      notify('Creaste tu cuenta. Agregá una tarjeta para ingresar dinero.');
      afterSignIn();
    });
  });

  $('#demo').addEventListener('click', (e) => {
    const button = e.currentTarget;
    button.disabled = true;
    button.textContent = 'Creando tu billetera…';
    createDemoWallet()
      .then(() => {
        notify('Listo: tenés una billetera de prueba con $\u00a0250.000.');
        afterSignIn();
      })
      .catch(fail)
      .finally(() => {
        button.disabled = false;
        button.textContent = 'Usar una billetera de prueba';
      });
  });

  $('#logout').addEventListener('click', logout);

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

async function start() {
  bind();
  const saved = store.get(SESSION_KEY);
  if (saved?.refreshToken) {
    state.session = saved;
    try {
      await loadMe();
    } catch {
      signOutQuietly();
    }
  }
  renderChrome();
  route();
}

start();
