const root = document.querySelector('#app');
const sessionActions = document.querySelector('#session-actions');
const toastEl = document.querySelector('#toast');
const session = { token: null, role: null, name: null, csrf: null, view: 'home', restaurantId: null, restaurantName: null, restaurant: null, catalogPage: 0, catalogSearch: '', catalogCuisine: '', orderPage: 0, checkoutKey: null, checkoutStage: false, addressId: null, adminNotice: null, adminRestaurantQuery: '', adminRestaurantStatus: '', adminRestaurantPage: 0, adminRestaurantRows: [], selectedAdminRestaurant: null };
let toastTimer;
let csrfBootstrapPromise = null;
let trackingPollTimer = null;
let trackingOrderId = null;
let trackingMapInstance = null;
let trackingMapLayers = null;
let trackingRequestInFlight = false;
let trackingGeneration = 0;
const deliverySimulationStates = new Map();

const esc = value => String(value ?? '').replace(/[&<>"']/g, ch => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[ch]));
const money = value => new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' }).format(Number(value || 0));
function formatDateTime(value) {
  if (!value) return 'Date unavailable';
  const normalized = typeof value === 'string'
    ? value.replace(/(\.\d{3})\d+(?=(?:Z|[+-]\d{2}:?\d{2})?$)/i, '$1')
    : value;
  const date = new Date(normalized);
  if (Number.isNaN(date.getTime())) return 'Date unavailable';
  const day = new Intl.DateTimeFormat('en-GB', { day: '2-digit', month: 'short', year: 'numeric' }).format(date);
  const time = new Intl.DateTimeFormat('en-US', { hour: 'numeric', minute: '2-digit', hour12: true }).format(date);
  return `${day}, ${time}`;
}
function orderStatusMeta(status) {
  const value = String(status || 'UNKNOWN').toUpperCase();
  const labels = {
    PLACED: 'Placed', CONFIRMED: 'Restaurant accepted', PREPARING: 'Preparing',
    READY_FOR_PICKUP: 'Ready for pickup', ASSIGNED: 'Delivery partner assigned',
    PICKED_UP: 'Picked up', OUT_FOR_DELIVERY: 'Out for delivery', DELIVERED: 'Delivered',
    REJECTED: 'Rejected', CANCELLED: 'Cancelled', DELIVERY_FAILED: 'Delivery failed'
  };
  const tone = ['DELIVERED'].includes(value) ? 'success'
    : ['REJECTED', 'CANCELLED', 'DELIVERY_FAILED'].includes(value) ? 'danger'
      : ['PREPARING', 'READY_FOR_PICKUP', 'ASSIGNED', 'PICKED_UP', 'OUT_FOR_DELIVERY'].includes(value) ? 'progress'
        : value === 'CONFIRMED' ? 'accepted' : 'pending';
  return { value, label: labels[value] || value.replaceAll('_', ' '), tone };
}
function orderReferenceMarkup(order, compact = false) {
  const reference = String(order.orderNumber || order.id || 'Unavailable');
  const fullId = String(order.id ?? 'Unavailable');
  const short = reference.length > 22 ? `${reference.slice(0, 10)}…${reference.slice(-8)}` : reference;
  return `<details class="order-reference ${compact ? 'order-reference-compact' : ''}"><summary>Order ${esc(short)} <span>View full ID</span></summary><div class="order-reference-full"><span>Reference: ${esc(reference)}</span><code>Order ID: ${esc(fullId)}</code><button class="button outline small" type="button" data-action="copy-order-reference" data-value="${esc(fullId)}">Copy full ID</button></div></details>`;
}
function orderStatusMessage(status) {
  const messages = {
    PLACED: 'Your order has been placed and is waiting for the restaurant.',
    CONFIRMED: 'The restaurant accepted your order.',
    PREPARING: 'Your food is being prepared.',
    READY_FOR_PICKUP: 'Your order is ready for pickup.',
    ASSIGNED: 'A delivery partner has been assigned.',
    PICKED_UP: 'The delivery partner has picked up your order.',
    OUT_FOR_DELIVERY: 'Your order is out for delivery.',
    DELIVERED: 'Your order has been delivered.',
    REJECTED: 'The restaurant rejected this order.',
    CANCELLED: 'This order was cancelled.',
    DELIVERY_FAILED: 'Delivery could not be completed.'
  };
  return messages[String(status || '').toUpperCase()] || 'Order status is unavailable.';
}
function orderTimelineMarkup(status, placedAt) {
  const value = String(status || 'UNKNOWN').toUpperCase();
  const terminal = ['REJECTED', 'CANCELLED', 'DELIVERY_FAILED'].includes(value);
  const stages = [
    ['PLACED', 'Order placed'], ['CONFIRMED', 'Restaurant accepted'], ['PREPARING', 'Preparing'],
    ['READY_FOR_PICKUP', 'Ready for pickup'], ['ASSIGNED', 'Delivery partner assigned'],
    ['PICKED_UP', 'Picked up'], ['OUT_FOR_DELIVERY', 'Out for delivery'], ['DELIVERED', 'Delivered']
  ];
  const currentIndex = stages.findIndex(([state]) => state === value);
  const meta = orderStatusMeta(value);
  if (terminal || currentIndex < 0) {
    return `<div class="order-current-state order-current-state-${terminal ? 'terminal' : 'unknown'}"><span class="order-status-tag" data-order-status="${esc(meta.value)}">${esc(meta.label)}</span><p>${esc(orderStatusMessage(value))}</p><small>${terminal ? 'Status history is not available from the current order API.' : 'The current API returned an unrecognized order status.'}</small></div>`;
  }
  return `<div class="order-current-state"><span class="order-status-tag" data-order-status="${esc(meta.value)}">${esc(meta.label)}</span><p>${esc(orderStatusMessage(value))}</p><small>Latest order update time is not provided by the current API. Order placed ${esc(formatDateTime(placedAt))}.</small></div><ol class="order-timeline" aria-label="Order progress">${stages.map(([state, label], index) => {
    const complete = index <= currentIndex;
    const current = index === currentIndex;
    return `<li class="${complete ? 'is-complete' : ''} ${current ? 'is-current' : ''}" ${current ? 'aria-current="step"' : ''}><span class="order-timeline-marker" aria-hidden="true">${complete ? '✓' : ''}</span><div><strong>${label}</strong>${state === 'PLACED' && placedAt ? `<small>${esc(formatDateTime(placedAt))}</small>` : ''}</div></li>`;
  }).join('')}</ol>`;
}
function handleImageError(image) {
  if (image.dataset.fallbackAttempted !== 'true' && image.getAttribute('src') !== '/images/illustrative-food.png') {
    image.dataset.fallbackAttempted = 'true';
    image.src = '/images/illustrative-food.png';
    return;
  }
  image.classList.add('image-unavailable');
  image.alt = '';
  image.setAttribute('aria-hidden', 'true');
}
const decodeToken = token => {
  try {
    const encoded = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    const bytes = Uint8Array.from(atob(encoded.padEnd(Math.ceil(encoded.length / 4) * 4, '=')), ch => ch.charCodeAt(0));
    return JSON.parse(new TextDecoder().decode(bytes));
  } catch { return {}; }
};
const roleName = token => (decodeToken(token).authorities || []).map(v => String(v).replace(/^ROLE_/, '')).find(v => ['CUSTOMER', 'RESTAURANT', 'DELIVERY_PARTNER', 'ADMIN'].includes(v)) || null;

async function bootstrapCsrf() {
  if (csrfBootstrapPromise) return csrfBootstrapPromise;
  const bootstrap = (async () => {
    const response = await fetch('/api/v1/auth/csrf', { credentials: 'include' });
    const body = await response.json().catch(() => ({}));
    if (!response.ok || !body?.data?.token) throw new Error('Unable to synchronize the security token. Please retry.');
    session.csrf = body.data.token;
    return session.csrf;
  })();
  csrfBootstrapPromise = bootstrap;
  try {
    return await bootstrap;
  } finally {
    if (csrfBootstrapPromise === bootstrap) csrfBootstrapPromise = null;
  }
}

function reportCsrfHeaderSync(headerValue) {
  const matchesBootstrapToken = Boolean(session.csrf) && headerValue === session.csrf;
  console.info('[MEALISTA auth] CSRF bootstrap/header match:', matchesBootstrapToken);
}

async function request(path, options = {}, retry = true) {
  const method = (options.method || 'GET').toUpperCase();
  const csrfRequired = ['POST', 'PUT', 'PATCH', 'DELETE'].includes(method)
    && !['/api/v1/auth/login', '/api/v1/auth/register'].includes(path);
  if (csrfRequired) await bootstrapCsrf();
  const headers = new Headers(options.headers || {});
  if (session.token) headers.set('Authorization', `Bearer ${session.token}`);
  if (options.body && !(options.body instanceof FormData)) headers.set('Content-Type', 'application/json');
  if (csrfRequired) headers.set('X-XSRF-TOKEN', session.csrf);
  const response = await fetch(path, { ...options, headers, credentials: 'include' });
  if (response.status === 401 && retry && session.token) {
    await refreshSession();
    return request(path, options, false);
  }
  const payload = await response.json().catch(() => ({}));
  if (!response.ok) {
    const error = new Error(payload?.message || payload?.data?.message || `Request failed (${response.status})`);
    error.fieldErrors = Array.isArray(payload?.fieldErrors) ? payload.fieldErrors : [];
    throw error;
  }
  return payload?.data;
}

async function refreshSession(csrfAlreadyBootstrapped = false) {
  if (!csrfAlreadyBootstrapped || !session.csrf) await bootstrapCsrf();
  const csrfHeader = session.csrf || '';
  reportCsrfHeaderSync(csrfHeader);
  const response = await fetch('/api/v1/auth/refresh', {
    method: 'POST', credentials: 'include', headers: { 'X-XSRF-TOKEN': csrfHeader }
  });
  const payload = await response.json().catch(() => ({}));
  if (!response.ok || !payload?.data?.accessToken) { clearSession(); throw new Error('Your session expired. Please sign in again.'); }
  setToken(payload.data.accessToken);
}

function setToken(token) {
  session.token = token;
  session.role = roleName(token);
  const claims = decodeToken(token);
  session.name = claims.name || claims.given_name || claims.email || 'Signed in';
}
function clearSession() { session.token = null; session.role = null; session.name = null; session.view = 'home'; session.checkoutKey = null; session.checkoutStage = false; session.addressId = null; }
function notify(message, error = false) {
  clearTimeout(toastTimer); toastEl.textContent = message; toastEl.className = `toast show${error ? ' error' : ''}`;
  toastTimer = setTimeout(() => { toastEl.className = 'toast'; }, 3600);
}
function busy(message = 'Loading…') { root.innerHTML = `<div class="loading-card"><span class="spinner"></span><span>${esc(message)}</span></div>`; }
function sessionBar() {
  if (!session.token) { sessionActions.innerHTML = ''; return; }
  sessionActions.innerHTML = `<span class="session-name">${esc(session.name)} · ${esc(session.role || 'Account')}</span><button class="button secondary small" data-action="logout">Sign out</button>`;
}
function hero(title, description, eyebrow = 'Food delivery workspace') {
  return `<section class="hero"><div><div class="eyebrow">${esc(eyebrow)}</div><h1>${esc(title)}</h1><p>${esc(description)}</p></div><div class="hero-mark" aria-hidden="true">&amp;</div></section>`;
}
function pageError(error) { root.innerHTML = `<div class="error-box">${esc(error.message || 'Something went wrong.')}</div><div class="actions"><button class="button secondary" data-action="home">Return to dashboard</button></div>`; }

function renderAuth(register = false, portalRole = 'CUSTOMER', authError = '') {
  const portals = {
    CUSTOMER: { label: 'Customer', heading: 'Sign in to MEALISTA', description: 'Find something delicious and follow your order from kitchen to doorstep.' },
    RESTAURANT: { label: 'Restaurant', heading: 'Restaurant sign in', description: 'Manage your restaurant orders, kitchen workflow and menu.' },
    DELIVERY_PARTNER: { label: 'Delivery Partner', heading: 'Delivery partner sign in', description: 'Review delivery offers and manage your active deliveries.' },
    ADMIN: { label: 'Admin', heading: 'Admin sign in', description: 'Access MEALISTA administration with your authorized account.' }
  };
  if (!portals[portalRole]) portalRole = 'CUSTOMER';
  const portal = portals[portalRole];
  sessionBar();
  root.innerHTML = `<section class="panel form-card mealista-auth-card"><div class="auth-brand-mark" aria-hidden="true"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M3 10l2-6h14l2 6M4 10v10h16V10M3 10a3 3 0 0 0 6 0 3 3 0 0 0 6 0 3 3 0 0 0 6 0M9 20v-6h6v6"/></svg></div><div class="eyebrow">MEALISTA</div><h1>${register ? 'Create your customer account' : esc(portal.heading)}</h1><p class="subtle">${register ? 'Create an account to get started with MEALISTA.' : esc(portal.description)}</p>
    <nav class="auth-role-nav" aria-label="Choose sign-in page">${Object.entries(portals).map(([role, info]) => `<button type="button" class="auth-role-link ${role === portalRole ? 'active' : ''}" data-action="auth-role" data-role="${role}" ${role === portalRole ? 'aria-current="page"' : ''}>${esc(info.label)}</button>`).join('')}</nav>
    <form id="auth-form" data-register="${register}" data-role="${portalRole}">
      ${register ? '<div class="field"><label for="name">Full name</label><input id="name" name="name" maxlength="120" required autocomplete="name"></div><div class="field"><label for="phone">Phone</label><input id="phone" name="phone" maxlength="20" required autocomplete="tel"></div>' : ''}
      <div class="field"><label for="email">Email</label><input id="email" name="email" type="email" maxlength="190" required autocomplete="email"></div>
      <div class="field"><label for="password">Password</label><div class="auth-password-field"><input id="password" name="password" type="password" minlength="8" maxlength="72" required autocomplete="${register ? 'new-password' : 'current-password'}"><button type="button" class="auth-password-toggle" data-password-visibility aria-pressed="false">Show</button></div></div>
      <div id="form-error" class="error-box" ${authError ? '' : 'hidden'}>${esc(authError)}</div><button class="button" type="submit">${register ? 'Create account' : `Sign in as ${esc(portal.label)}`}</button>
    </form>${portalRole === 'CUSTOMER' || register ? `<div class="form-toggle"><span>${register ? 'Already registered?' : 'New customer?'}</span><button class="button link" data-action="auth-toggle" data-register="${register}" data-role="CUSTOMER">${register ? 'Sign in' : 'Create an account'}</button></div>` : '<div class="form-toggle"><span>Need a customer account?</span><button class="button link" data-action="auth-role" data-role="CUSTOMER">Customer sign in</button></div>'}${portalRole === 'RESTAURANT' && !register ? '<div class="form-toggle restaurant-registration-prompt"><span>New to MEALISTA?</span><button class="button link" data-action="restaurant-register">Register your restaurant for free</button></div>' : ''}
  </section>`;
}

function renderRestaurantRegistration(message = '', isSuccess = false) {
  sessionBar();
  root.innerHTML = `<section class="panel restaurant-self-registration-card"><div class="eyebrow">MEALISTA · Free restaurant registration</div><h1>Register your restaurant</h1><p class="subtle">Create your owner account and submit your restaurant for Admin approval. There is no registration fee.</p>${message ? `<div class="${isSuccess ? 'notice' : 'error-box'}" role="status">${esc(message)}</div>` : ''}
    <form id="restaurant-self-registration-form" class="restaurant-self-registration-form">
      <fieldset><legend>Owner account</legend><div class="restaurant-registration-fields"><div class="field"><label for="restaurant-register-owner-name">Owner full name</label><input id="restaurant-register-owner-name" name="ownerName" maxlength="120" required autocomplete="name"></div><div class="field"><label for="restaurant-register-email">Email</label><input id="restaurant-register-email" name="email" type="email" maxlength="190" required autocomplete="email"></div><div class="field"><label for="restaurant-register-owner-phone">Phone number</label><input id="restaurant-register-owner-phone" name="ownerPhone" type="tel" pattern="[+0-9() -]{7,20}" maxlength="20" required autocomplete="tel"></div><div class="field"><label for="restaurant-register-password">Password</label><input id="restaurant-register-password" name="password" type="password" minlength="8" maxlength="72" required autocomplete="new-password"></div></div></fieldset>
      <fieldset><legend>Restaurant profile</legend><div class="restaurant-registration-fields"><div class="field"><label for="restaurant-register-name">Restaurant name</label><input id="restaurant-register-name" name="restaurantName" maxlength="150" required></div><div class="field"><label for="restaurant-register-cuisine">Cuisine</label><input id="restaurant-register-cuisine" name="cuisine" maxlength="80" required></div><div class="field"><label for="restaurant-register-restaurant-phone">Restaurant phone number</label><input id="restaurant-register-restaurant-phone" name="restaurantPhone" type="tel" pattern="[+0-9() -]{7,20}" maxlength="20" required></div><div class="field"><label for="restaurant-register-city">City</label><input id="restaurant-register-city" name="city" maxlength="80" required></div><div class="field restaurant-registration-wide"><label for="restaurant-register-address">Restaurant address</label><input id="restaurant-register-address" name="addressLine" maxlength="190" required autocomplete="street-address"></div></div></fieldset>
      <p class="restaurant-registration-feedback" data-feedback role="alert" hidden></p><button class="button restaurant-registration-submit" type="submit">Submit free application</button>
    </form><div class="form-toggle"><span>Already registered?</span><button class="button link" data-action="auth-role" data-role="RESTAURANT">Log in</button></div><button class="button link" data-action="home">Back to MEALISTA</button></section>`;
}

async function clearLoginAfterRoleMismatch() {
  try {
    await bootstrapCsrf();
    await fetch('/api/v1/auth/logout', {
      method: 'POST', credentials: 'include', headers: { 'X-XSRF-TOKEN': session.csrf || '' }
    });
  } catch { /* local sign-out still proceeds if the cleanup request is unavailable */ }
  clearSession();
}

root.addEventListener('click', event => {
  const toggle = event.target.closest('[data-password-visibility]');
  if (!toggle) return;
  const input = toggle.closest('.auth-password-field')?.querySelector('input');
  if (!input) return;
  const visible = input.type === 'password';
  input.type = visible ? 'text' : 'password';
  toggle.textContent = visible ? 'Hide' : 'Show';
  toggle.setAttribute('aria-pressed', String(visible));
});

function nav(tabs) {
  return `<nav class="tabs">${tabs.map(([key, label]) => {
    const iconLabel = key === 'cart' ? 'Cart' : label;
    if (session.role === 'CUSTOMER' && ['orders', 'account', 'cart'].includes(key)) {
      return `<button class="tab customer-icon-tab ${session.view === key ? 'active' : ''}" data-action="view" data-view="${key}" aria-label="${esc(iconLabel)}" title="${esc(iconLabel)}" ${session.view === key ? 'aria-current="page"' : ''}>${customerIcon(key)}<span class="sr-only">${esc(iconLabel)}</span></button>`;
    }
    return `<button class="tab ${session.view === key ? 'active' : ''}" data-action="view" data-view="${key}" ${session.view === key ? 'aria-current="page"' : ''}>${esc(label)}</button>`;
  }).join('')}</nav>`;
}

function customerIcon(name) {
  const icons = {
    orders: '<rect x="4" y="4" width="16" height="18" rx="2"/><path d="M9 2h6v4H9zM8 11h8M8 15h8M8 19h5"/>',
    account: '<circle cx="12" cy="8" r="5"/><path d="M20 21a8 8 0 0 0-16 0"/>',
    cart: '<circle cx="9" cy="21" r="1"/><circle cx="20" cy="21" r="1"/><path d="M1 1h4l2.7 13.4a2 2 0 0 0 2 1.6h9.7a2 2 0 0 0 2-1.6L23 6H6"/>',
    preview: '<path d="m7 10 5 5 5-5"/>'
  };
  return `<svg class="mealista-icon" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false">${icons[name] || ''}</svg>`;
}

function customerFloatingCartMarkup() {
  return `<div class="customer-cart-float">
    <button class="customer-cart-float-button" type="button" data-action="view" data-view="cart" aria-label="Open cart" title="Open cart">
      ${customerIcon('cart')}<span class="customer-cart-count" aria-live="polite">…</span>
    </button>
    <button class="customer-cart-preview-toggle" type="button" data-action="customer-cart-preview-toggle" aria-label="Show cart preview" title="Show cart preview" aria-expanded="false">${customerIcon('preview')}</button>
    <section class="customer-cart-preview" aria-label="Cart preview" aria-hidden="true"><div class="cart-preview-loading"><span class="spinner"></span>Loading cart…</div></section>
  </div>`;
}

function setCustomerCartPreview(open) {
  const floating = document.querySelector('.customer-cart-float');
  if (!floating) return;
  floating.classList.toggle('is-preview-open', open);
  floating.querySelector('.customer-cart-preview')?.setAttribute('aria-hidden', String(!open));
  floating.querySelector('.customer-cart-preview-toggle')?.setAttribute('aria-expanded', String(open));
}

async function refreshCustomerFloatingCart() {
  const floating = document.querySelector('.customer-cart-float');
  if (!floating || session.role !== 'CUSTOMER' || session.view === 'cart') return;
  try {
    const cart = await request('/api/v1/cart');
    if (!floating.isConnected || session.role !== 'CUSTOMER' || session.view === 'cart') return;
    const count = Math.max(0, Number(cart?.totalItemCount) || 0);
    const countBadge = floating.querySelector('.customer-cart-count');
    const openButton = floating.querySelector('.customer-cart-float-button');
    if (countBadge) countBadge.textContent = count > 99 ? '99+' : String(count);
    openButton?.setAttribute('aria-label', `Open cart, ${count} ${count === 1 ? 'item' : 'items'}`);
    const preview = floating.querySelector('.customer-cart-preview');
    if (!preview) return;
    const items = cart?.items || [];
    preview.innerHTML = `<div class="cart-preview-heading"><div><span class="eyebrow">Quick preview</span><h2>Your cart</h2></div><span class="tag">${count}</span></div>${items.length ? `<div class="cart-preview-items">${items.slice(0, 4).map(item => `<div><span>${esc(item.name)}</span><strong>× ${esc(item.quantity)}</strong></div>`).join('')}${items.length > 4 ? `<small class="cart-preview-more">And ${items.length - 4} more</small>` : ''}</div><div class="cart-preview-subtotal"><span>Subtotal</span><strong>${money(cart.subtotal)}</strong></div>` : '<p class="cart-preview-empty">Your cart is empty.</p>'}<button class="button customer-preview-view" type="button" data-action="view" data-view="cart">View cart <span aria-hidden="true">→</span></button>`;
  } catch {
    if (!floating.isConnected) return;
    floating.querySelector('.customer-cart-count').textContent = '—';
    floating.querySelector('.customer-cart-float-button')?.setAttribute('aria-label', 'Open cart');
    floating.querySelector('.customer-cart-preview').innerHTML = '<p class="cart-preview-empty">Cart details are temporarily unavailable.</p><button class="button customer-preview-view" type="button" data-action="view" data-view="cart">Open cart</button>';
  }
}
async function showHome() {
  if (session.view !== 'order-detail') stopDeliveryTracking();
  sessionBar();
  if (!session.token) {
    root.innerHTML = `${hero('Good Food. Great Moments.', 'Browse local restaurants and follow every step from order to doorstep.', 'A calmer way to order')}<section class="panel"><div class="section-head"><h2>Your next meal starts here</h2><span class="tag">Customer · Restaurant · Delivery · Admin</span></div><p class="subtle">Sign in to continue, create a customer account, or submit a free restaurant application.</p><div class="actions"><button class="button" data-action="login">Sign in</button><button class="button secondary" data-action="register">Create customer account</button><button class="button restaurant-registration-cta" data-action="restaurant-register">Register Your Restaurant — Free</button></div></section>`;
    return;
  }
  const config = {
    CUSTOMER: [['catalog', 'Discover'], ['cart', 'Your cart'], ['orders', 'Orders'], ['account', 'Account']],
    RESTAURANT: [['restaurant-overview', 'Overview'], ['restaurant-orders', 'Orders'], ['restaurant-kitchen', 'Kitchen'], ['restaurant-menu', 'Menu management'], ['restaurant-delivery', 'Delivery'], ['restaurant-profile', 'My restaurant']],
    DELIVERY_PARTNER: [['offers', 'Delivery offers'], ['open-orders', 'Open orders']],
    ADMIN: [['pending-restaurants', 'Restaurant review'], ['all-restaurants', 'All Restaurants'], ['admin-accounts', 'Account management'], ['recovery-cases', 'Recovery cases']]
  };
  if (!config[session.role]) { root.innerHTML = `${hero('Account role unavailable', 'The signed-in account does not contain one of the supported application roles.')}<div class="error-box">Ask an administrator to review the account role.</div>`; return; }
  const allowedViews = config[session.role].map(([key]) => key);
  if (session.role === 'CUSTOMER') allowedViews.push('menu', 'restaurant-detail', 'dish-detail', 'order-detail', 'account');
  if (session.role === 'RESTAURANT') allowedViews.push('restaurant-order-detail');
  if (!allowedViews.includes(session.view)) session.view = config[session.role][0][0];
  if (session.role === 'CUSTOMER' && session.view === 'catalog') {
    root.innerHTML = `<div id="view-content"><div class="loading-card"><span class="spinner"></span><span>Loading live restaurants…</span></div></div>${customerFloatingCartMarkup()}`;
    await loadView();
    void refreshCustomerFloatingCart();
    return;
  }
  if (session.role === 'CUSTOMER') {
    root.innerHTML = `${nav(config.CUSTOMER)}<div id="view-content"><div class="loading-card"><span class="spinner"></span><span>Loading your account…</span></div></div>${session.view === 'cart' ? '' : customerFloatingCartMarkup()}`;
    await loadView();
    void refreshCustomerFloatingCart();
    return;
  }
  if (session.role === 'RESTAURANT') {
    const icons = ['▦', '▤', '♨', '☷', '➜', '⌂'];
    root.innerHTML = `<div class="restaurant-shell"><aside class="restaurant-sidebar"><a class="restaurant-brand" href="#restaurant-overview" data-action="view" data-view="restaurant-overview"><span>F</span><strong>MEALISTA</strong></a><div class="restaurant-nav-label">Restaurant workspace</div><nav aria-label="Restaurant navigation">${config.RESTAURANT.map(([key,label],i) => `<button class="restaurant-nav-link ${session.view === key || (key === 'restaurant-orders' && session.view === 'restaurant-order-detail') ? 'active' : ''}" data-action="view" data-view="${key}"><span aria-hidden="true">${icons[i]}</span>${esc(label)}</button>`).join('')}</nav><p>Good Food. Great Moments.</p></aside><section class="restaurant-workspace"><header class="restaurant-workspace-header"><div><span class="eyebrow">MEALISTA operations</span><h1>${esc(config.RESTAURANT.find(([key]) => key === session.view)?.[1] || 'Order details')}</h1></div></header><div id="view-content"><div class="loading-card"><span class="spinner"></span><span>Loading workspace…</span></div></div></section></div>`;
    await loadView(); return;
  }
  if (session.role === 'DELIVERY_PARTNER') {
    root.innerHTML = `<div class="delivery-shell"><aside class="delivery-sidebar"><div class="delivery-brand"><span aria-hidden="true">F</span><strong>MEALISTA</strong></div><div class="delivery-nav-label">Delivery workspace</div>${nav(config.DELIVERY_PARTNER)}</aside><section class="delivery-workspace"><header class="delivery-workspace-header"><span class="eyebrow">MEALISTA delivery</span><h1>${session.view === 'open-orders' ? 'Open orders' : 'Delivery offers'}</h1><p>Review available requests and manage your delivery steps.</p></header><div id="view-content"><div class="loading-card"><span class="spinner"></span><span>Loading delivery workspace…</span></div></div></section></div>`;
    await loadView(); return;
  }
  if (session.role === 'ADMIN') {
    const adminTitle = { 'pending-restaurants': 'Restaurant review', 'all-restaurants': 'All Restaurants', 'admin-restaurant-detail': 'Restaurant details', 'admin-accounts': 'Account management', 'recovery-cases': 'Recovery cases' }[session.view];
    root.innerHTML = `<div class="admin-shell"><aside class="admin-sidebar"><div class="admin-brand"><span aria-hidden="true">F</span><strong>MEALISTA</strong></div><div class="admin-nav-label">Admin workspace</div>${nav(config.ADMIN)}</aside><section class="admin-workspace"><header class="admin-workspace-header"><span class="eyebrow">MEALISTA administration</span><h1>${esc(adminTitle)}</h1><p>Review applications, provision operational accounts and manage recovery cases.</p></header><div id="view-content"><div class="loading-card"><span class="spinner"></span><span>Loading admin workspace…</span></div></div></section></div>`;
    await loadView(); return;
  }
  const titles = { RESTAURANT: ['Your service, in motion.', 'Review orders and move preparation forward.'], DELIVERY_PARTNER: ['Every delivery, clearly tracked.', 'Review offers and eligible open orders.'], ADMIN: ['Operations at a glance.', 'Review restaurant applications and recovery cases.'] };
  root.innerHTML = `${hero(...titles[session.role], session.role.replace('_', ' '))}${nav(config[session.role])}<div id="view-content"><div class="loading-card"><span class="spinner"></span><span>Loading workspace…</span></div></div>`;
  await loadView();
}

async function loadView() {
  const target = document.querySelector('#view-content'); if (!target) return;
  stopDeliveryTracking();
  target.innerHTML = '<div class="loading-card"><span class="spinner"></span><span>Loading live information…</span></div>';
  try {
    if (session.role === 'CUSTOMER') return await customerView(target);
    if (session.role === 'RESTAURANT') return await restaurantView(target);
    if (session.role === 'DELIVERY_PARTNER') return await deliveryView(target);
    if (session.role === 'ADMIN') return await adminView(target);
  } catch (error) { target.innerHTML = `<div class="error-box">${esc(error.message)}</div>${session.role === 'CUSTOMER' && session.view === 'catalog' ? '<button class="button secondary" data-action="dish-refresh">Retry discovery</button>' : session.role === 'ADMIN' && session.view === 'admin-accounts' ? '<button class="button secondary" data-action="reload">Retry account management</button>' : ''}`; }
}

async function customerView(target) {
  if (session.view === 'catalog') return dishDiscovery(target);
  if (session.view === 'dish-detail') return dishDetail(target);
  if (session.view === 'menu') {
    const page = await request(`/api/v1/restaurants/${session.restaurantId}/menu?page=0&size=100`);
    const items = page?.content || [];
    target.innerHTML = `<div class="page-heading"><div><span class="eyebrow">Fresh from the kitchen</span><h1>${esc(session.restaurantName || 'Restaurant menu')}</h1><p>Explore the menu and add a favourite to your cart.</p></div><button class="button secondary" data-action="view" data-view="catalog">Back to discovery</button></div>${items.length ? `<div class="menu-grid">${items.map(i => `<article class="menu-card">${dishPhoto(i)}<div class="menu-card-body"><div class="menu-card-title"><div><h2>${esc(i.name)}</h2><span>${esc(i.categoryName || 'From the menu')}</span></div><span class="tag">${i.vegetarian ? 'Vegetarian' : 'Kitchen pick'}</span></div><p>${esc(i.description || 'Prepared fresh by the restaurant.')}</p><div class="menu-card-footer"><strong>${money(i.price)}</strong><button class="button small" data-action="add-cart" data-id="${i.id}">Add to cart</button></div></div></article>`).join('')}</div>` : '<div class="empty"><strong>No orderable items</strong>This restaurant has no currently available, in-stock menu items.</div>'}`;
    return;
  }
  if (session.view === 'restaurant-detail') {
    const r = session.restaurant;
    target.innerHTML = r ? `<div class="page-heading"><div><span class="eyebrow">Restaurant details</span><h1>${esc(r.name)}</h1><p>${esc(r.cuisine || 'Restaurant')}${r.city ? ` · ${esc(r.city)}` : ''}</p></div><button class="button secondary" data-action="view" data-view="catalog">Back to discovery</button></div><section class="detail-panel"><div class="dish-shop-placeholder" aria-hidden="true">MEALISTA</div><div><h2>About this kitchen</h2><p>${esc(r.description || 'Explore the restaurant’s current menu and available items.')}</p><p>${esc(r.locationName || r.city || 'Location details unavailable')}</p>${r.ratingCount ? `<p>${esc(r.ratingAverage)} average from ${esc(r.ratingCount)} ratings</p>` : '<p>Ratings are not available yet.</p>'}<button class="button" data-action="menu" data-id="${r.id}" data-name="${esc(r.name)}">Explore menu</button></div></section>` : '<div class="empty">Restaurant details are no longer available. Return to discovery and choose a restaurant.</div>';
    return;
  }
  if (session.view === 'order-detail') {
    const order = session.selectedOrder;
    const showTracking = Boolean(order);
    target.innerHTML = order ? `<div class="page-heading order-detail-heading"><div><span class="eyebrow">Customer order</span><h1>Order details</h1>${orderReferenceMarkup(order)}<p class="order-placed-at">Placed ${esc(formatDateTime(order.placedAt))}</p></div><button class="button secondary" data-action="view" data-view="orders">Back to orders</button></div><section class="order-progress-panel"><div class="section-head"><div><span class="eyebrow">Your order</span><h2>Status timeline</h2></div></div><div id="order-status-timeline">${orderTimelineMarkup(order.status, order.placedAt)}</div></section><section class="detail-panel order-detail-panel"><div><h2>Items and totals</h2><div class="order-lines">${(order.items || []).map(item => `<div><span>${esc(item.quantity)} × ${esc(item.name)}</span><strong>${money(item.lineTotal)}</strong></div>`).join('')}</div><div class="order-totals"><div><span>Subtotal</span><strong>${money(order.subtotal)}</strong></div><div><span>Delivery</span><strong>${money(order.deliveryFee)}</strong></div><div><span>Tax</span><strong>${money(order.tax)}</strong></div><div class="order-total"><span>Total</span><strong>${money(order.total)}</strong></div></div></div><aside><h2>Delivery address</h2><p>${esc(order.addressSnapshot?.line1 || '')}${order.addressSnapshot?.line2 ? `, ${esc(order.addressSnapshot.line2)}` : ''}</p><p>${esc(order.addressSnapshot?.city || '')} ${esc(order.addressSnapshot?.pincode || '')}</p><p>Payment: ${esc(order.paymentMethod === 'DEMO' ? 'Simulated demo · no real money collected' : `Cash on delivery · ${order.paymentStatus || 'unknown'}`)}</p></aside></section>${showTracking ? `<section class="tracking-panel" aria-live="polite"><div class="tracking-panel-heading"><div><span class="eyebrow">Track order</span><h2>Delivery map</h2></div><span id="tracking-delivery-status" class="order-status-tag" data-order-status="${esc(order.status)}">${esc(orderStatusMeta(order.status).label)}</span></div><div id="delivery-map" class="delivery-map" role="region" aria-label="Interactive delivery map"></div><div class="tracking-legend"><span><i class="restaurant-dot"></i>Restaurant</span><span><i class="destination-dot"></i>Delivery address</span><span><i class="partner-dot"></i>Delivery partner</span></div><div class="tracking-metrics"><div><span>Route distance</span><strong id="tracking-distance">—</strong></div><div><span>Estimated travel time</span><strong id="tracking-eta">—</strong></div><div><span>Partner location updated</span><strong id="tracking-updated">—</strong></div></div><p id="tracking-source" class="tracking-source" hidden></p><p id="tracking-warning" class="tracking-warning" hidden></p><p id="tracking-message" class="subtle" role="status">Loading real delivery information…</p><div class="tracking-map-attribution">Map tiles © OpenStreetMap contributors</div></section>` : ''}` : '<div class="empty">Order details could not be loaded. Return to your order history.</div>';
    if (showTracking) startDeliveryTracking(order.id);
    return;
  }
  if (session.view === 'cart') {
    return await customerCheckoutView(target);
  }
  if (session.view === 'account') {
    return await customerAccountView(target);
  }
  const page = await request(`/api/v1/orders?page=${session.orderPage}&size=12`); const rows = page?.content || [];
  target.innerHTML = `<div class="page-heading"><div><span class="eyebrow">Your table, your timeline</span><h1>Order history</h1><p>${page.totalElements} ${page.totalElements === 1 ? 'order' : 'orders'} on your account.</p></div><button class="button secondary" data-action="view" data-view="catalog">Discover restaurants</button></div>${rows.length ? `<div class="order-grid">${rows.map(o => orderCard(o, false)).join('')}</div><div class="catalog-pagination"><button class="button secondary" data-action="order-page" data-page="${page.page - 1}" ${page.first ? 'disabled' : ''}>Previous</button><span>Page ${page.page + 1} of ${Math.max(1, page.totalPages)}</span><button class="button secondary" data-action="order-page" data-page="${page.page + 1}" ${page.last ? 'disabled' : ''}>Next</button></div>` : '<div class="empty"><strong>No orders yet</strong>Your successful demo checkouts will appear here. No real money is collected by demo checkout.</div>'}`;
}

function stopDeliveryTracking() {
  trackingGeneration++;
  if (trackingPollTimer) clearTimeout(trackingPollTimer);
  trackingPollTimer = null;
  trackingOrderId = null;
  trackingRequestInFlight = false;
  window.removeEventListener('resize', invalidateTrackingMap);
  document.removeEventListener('visibilitychange', handleTrackingVisibility);
  if (trackingMapInstance) trackingMapInstance.remove();
  trackingMapInstance = null;
  trackingMapLayers = null;
}

function startDeliveryTracking(orderId) {
  stopDeliveryTracking();
  trackingOrderId = String(orderId);
  const generation = trackingGeneration;
  const container = document.querySelector('#delivery-map');
  if (container && window.L) {
    trackingMapInstance = window.L.map(container, { scrollWheelZoom: false }).setView([20, 78], 5);
    const tiles = window.L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
      maxZoom: 19, attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
    });
    tiles.on('tileerror', () => {
      const warning = document.querySelector('#tracking-warning');
      if (warning && !warning.textContent.includes('Map tiles')) {
        warning.textContent = `${warning.textContent} Map tiles are unavailable; check internet access or tile-provider availability.`.trim();
        warning.hidden = false;
      }
    }).addTo(trackingMapInstance);
    trackingMapLayers = { restaurant: null, destination: null, partner: null, route: null, fitted: false };
    setTimeout(() => { if (generation === trackingGeneration) trackingMapInstance?.invalidateSize(); }, 120);
    window.addEventListener('resize', invalidateTrackingMap, { passive: true });
  } else if (container) {
    const warning = document.querySelector('#tracking-warning');
    warning.textContent = 'The map library did not load. Delivery status and distance details may still be available.';
    warning.hidden = false;
  }
  document.addEventListener('visibilitychange', handleTrackingVisibility);
  void refreshDeliveryTracking(generation);
}

function invalidateTrackingMap() { trackingMapInstance?.invalidateSize(); }
function handleTrackingVisibility() {
  if (document.visibilityState === 'visible' && trackingOrderId && !trackingRequestInFlight) {
    if (trackingPollTimer) clearTimeout(trackingPollTimer);
    void refreshDeliveryTracking(trackingGeneration);
  }
}

async function refreshDeliveryTracking(generation) {
  if (generation !== trackingGeneration || !trackingOrderId || trackingRequestInFlight || document.visibilityState !== 'visible') return;
  trackingRequestInFlight = true;
  let terminal = false;
  try {
    const data = await request(`/api/v1/orders/${encodeURIComponent(trackingOrderId)}/delivery-tracking`);
    if (generation !== trackingGeneration || !document.querySelector('#delivery-map')) return;
    renderDeliveryTracking(data);
    if (['DELIVERED', 'REJECTED', 'CANCELLED', 'DELIVERY_FAILED'].includes(data.orderStatus)
        || data.trackingStatus === 'DELIVERY_COMPLETED') terminal = true;
  } catch (error) {
    if (generation === trackingGeneration) {
      const message = document.querySelector('#tracking-message');
      if (message) message.textContent = error.message || 'Delivery tracking is temporarily unavailable.';
    }
  } finally {
    trackingRequestInFlight = false;
    if (generation === trackingGeneration && trackingOrderId && !terminal && document.visibilityState === 'visible'
        && document.querySelector('#delivery-map')) {
      trackingPollTimer = setTimeout(() => void refreshDeliveryTracking(generation), 8000);
    }
  }
}

function renderDeliveryTracking(data) {
  const status = document.querySelector('#tracking-delivery-status');
  const distance = document.querySelector('#tracking-distance');
  const eta = document.querySelector('#tracking-eta');
  const updated = document.querySelector('#tracking-updated');
  const source = document.querySelector('#tracking-source');
  const warning = document.querySelector('#tracking-warning');
  const message = document.querySelector('#tracking-message');
  if (!status || !distance || !eta || !updated || !warning || !message) return;
  status.textContent = String(data.orderStatus || 'Unknown').replaceAll('_', ' ');
  const statusMeta = orderStatusMeta(data.orderStatus);
  status.textContent = statusMeta.label;
  status.dataset.orderStatus = statusMeta.value;
  const timeline = document.querySelector('#order-status-timeline');
  if (timeline) timeline.innerHTML = orderTimelineMarkup(data.orderStatus, session.selectedOrder?.placedAt);
  distance.textContent = data.route?.distanceMeters == null ? '—' : `${(Number(data.route.distanceMeters) / 1000).toFixed(1)} km`;
  eta.textContent = data.route?.durationSeconds == null ? '—' : `${Math.max(1, Math.ceil(Number(data.route.durationSeconds) / 60))} min`;
  updated.textContent = data.partnerLocationUpdatedAt ? formatDateTime(data.partnerLocationUpdatedAt) : 'Not available';
  if (source) {
    source.textContent = data.locationSource === 'SIMULATED' ? 'SIMULATED GPS · demonstration coordinates, not real GPS' : '';
    source.hidden = data.locationSource !== 'SIMULATED';
  }
  const warnings = [];
  if (data.partnerLocationFresh === false && data.deliveryPartner) warnings.push('Partner location is stale. The marker shows the last recorded position.');
  if (data.trackingStatus === 'WAITING_FOR_PARTNER_ACCEPTANCE') warnings.push('Waiting for the delivery partner to accept the offer.');
  if (data.trackingStatus === 'NO_ASSIGNMENT') warnings.push('A delivery partner has not been assigned yet.');
  if (data.trackingStatus === 'PARTNER_COORDINATES_MISSING') warnings.push('Partner coordinates are not available.');
  if (!data.restaurant) warnings.push('Restaurant coordinates are not configured.');
  if (!data.destination) warnings.push('This saved delivery address has no coordinates.');
  if (!data.deliveryPartner && ['ACTIVE', 'PARTNER_LOCATION_STALE'].includes(data.trackingStatus)) warnings.push('Partner coordinates are not available.');
  if (data.route?.status === 'ROUTE_UNAVAILABLE') warnings.push('Road routing is temporarily unavailable.');
  if (data.route?.status === 'ROUTE_STALE') warnings.push('Showing the most recent route while a fresh route is unavailable.');
  if (data.route?.status === 'ROUTE_REFRESH_THROTTLED') warnings.push('Route refresh is throttled; the route may lag behind the latest marker.');
  if (!window.L) warnings.push('The map library did not load. Check the internet connection and reload this page.');
  warning.textContent = warnings.join(' ');
  warning.hidden = warnings.length === 0;
  message.textContent = data.route?.geometry ? 'Road route and current delivery information from MEALISTA tracking.'
    : data.trackingStatus === 'DELIVERY_COMPLETED' ? 'Delivery completed.'
      : data.trackingStatus === 'NO_ASSIGNMENT' ? 'Waiting for a delivery partner to be assigned.'
        : data.trackingStatus === 'WAITING_FOR_PARTNER_ACCEPTANCE' ? 'A delivery offer is awaiting the partner’s response.'
          : warnings.length ? 'Live map details are partial; order status is still available.' : 'Route details are not available from the tracking API.';
  updateTrackingMap(data);
}

function updateTrackingMap(data) {
  if (!trackingMapInstance || !trackingMapLayers) return;
  const L = window.L;
  const specs = [
    ['restaurant', data.restaurant, 'Restaurant', '#f39a45'],
    ['destination', data.destination, 'Delivery address', '#477bce'],
    ['partner', data.deliveryPartner, 'Delivery partner', '#2f9b70']
  ];
  const bounds = [];
  for (const [key, point, label, color] of specs) {
    if (!point || !Number.isFinite(Number(point.latitude)) || !Number.isFinite(Number(point.longitude))) {
      if (trackingMapLayers[key]) trackingMapInstance.removeLayer(trackingMapLayers[key]);
      trackingMapLayers[key] = null;
      continue;
    }
    const latLng = [Number(point.latitude), Number(point.longitude)]; bounds.push(latLng);
    if (!trackingMapLayers[key]) {
      trackingMapLayers[key] = L.circleMarker(latLng, { radius: 9, color, fillColor: color, fillOpacity: 0.95, weight: 3 })
        .bindTooltip(label, { direction: 'top' }).addTo(trackingMapInstance);
    } else trackingMapLayers[key].setLatLng(latLng);
  }
  const coordinates = data.route?.geometry?.coordinates;
  if (Array.isArray(coordinates) && coordinates.length >= 2) {
    const points = coordinates.filter(pair => Array.isArray(pair) && pair.length >= 2)
      .map(([lon, lat]) => [Number(lat), Number(lon)]).filter(pair => pair.every(Number.isFinite));
    if (points.length >= 2) {
      if (trackingMapLayers.route) trackingMapInstance.removeLayer(trackingMapLayers.route);
      trackingMapLayers.route = L.polyline(points, { color: '#477bce', weight: 5, opacity: 0.82,
        dashArray: data.route.status === 'ROUTE_STALE' || data.route.status === 'ROUTE_REFRESH_THROTTLED' ? '8 7' : null })
        .addTo(trackingMapInstance);
      if (!trackingMapLayers.fitted) bounds.push(...points);
    }
  } else if (trackingMapLayers.route) {
    trackingMapInstance.removeLayer(trackingMapLayers.route);
    trackingMapLayers.route = null;
  }
  if (bounds.length && !trackingMapLayers.fitted) {
    trackingMapInstance.fitBounds(L.latLngBounds(bounds).pad(0.15), { maxZoom: 15 });
    trackingMapLayers.fitted = true;
  }
}

async function customerAccountView(target) {
  const page = await request('/api/v1/orders?page=0&size=4');
  const orders = page?.content || [];
  const name = session.name || 'Customer';
  target.innerHTML = `<section class="customer-account">
    <header class="customer-account-hero"><div class="customer-account-identity"><span class="customer-account-avatar" aria-hidden="true">${esc(name.slice(0, 1).toUpperCase())}</span><div><span class="eyebrow">Your MEALISTA account</span><h1>${esc(name)}</h1><p>Customer account</p></div></div><div class="customer-account-actions"><button class="button" data-action="view" data-view="orders">Order history</button><button class="button secondary" data-action="view" data-view="cart">Open cart</button></div></header>
    <section class="customer-account-summary" aria-label="Account overview"><article class="customer-account-stat"><span class="eyebrow">Order history</span><strong>${esc(page?.totalElements ?? orders.length)}</strong><span>orders on this account</span></article><article class="customer-account-note"><span class="eyebrow">Account details</span><h2>Welcome back</h2><p>This view uses your signed-in account name and order history. Profile editing is not available in the current customer interface.</p></article></section>
    <section class="customer-recent-orders"><div class="section-head"><div><span class="eyebrow">Your latest activity</span><h2>Recent orders</h2></div><button class="button outline" data-action="view" data-view="orders">See all orders</button></div>
    ${orders.length ? `<div class="customer-recent-grid">${orders.map(order => `<article class="customer-recent-card"><div class="customer-recent-top"><div><span class="eyebrow">${esc(order.orderNumber || `Order ${order.id}`)}</span><p>${esc(formatDateTime(order.placedAt))}</p></div><span class="tag">${esc(String(order.status || 'Unknown').replaceAll('_', ' '))}</span></div><p class="customer-recent-items">${esc(order.items?.map(item => `${item.quantity} × ${item.name}`).join(' · ') || 'Order details available')}</p><div class="customer-recent-bottom"><strong>${money(order.total)}</strong><button class="button secondary small" data-action="order-detail" data-id="${esc(order.id)}">View details</button></div></article>`).join('')}</div>` : '<div class="empty"><strong>No orders yet</strong>Your orders will appear here after checkout.</div>'}</section>
    <section class="customer-account-links" aria-label="Customer shortcuts"><button class="customer-shortcut" data-action="view" data-view="catalog"><span aria-hidden="true">⌕</span><span><strong>Discover food</strong><small>Browse dishes and restaurants</small></span><b aria-hidden="true">→</b></button><button class="customer-shortcut" data-action="view" data-view="cart"><span aria-hidden="true">▱</span><span><strong>Your cart</strong><small>Review items before checkout</small></span><b aria-hidden="true">→</b></button></section>
  </section>`;
}

let dishCatalog = [];
let dishCatalogLoaded = false;
let dishSelection = null;

function openGuestSigninPrompt() {
  const modal = document.querySelector('.guest-signin-modal');
  if (!modal) return;
  modal.hidden = false;
  const closeButton = modal.querySelector('.guest-signin-close');
  closeButton?.focus();
}

function closeGuestSigninPrompt() {
  const modal = document.querySelector('.guest-signin-modal');
  if (modal) modal.hidden = true;
  document.querySelector('.app-shell')?.removeAttribute('inert');
  document.querySelector('#guest-modal-preview')?.removeAttribute('inert');
}

async function collectPages(url) {
  const first = await request(`${url}${url.includes('?') ? '&' : '?'}page=0&size=100`);
  const rows = [...(first?.content || [])];
  for (let page = 1; page < (first?.totalPages || 0); page++) {
    const next = await request(`${url}${url.includes('?') ? '&' : '?'}page=${page}&size=100`);
    rows.push(...(next?.content || []));
  }
  return rows;
}

async function loadDishCatalog() {
  if (dishCatalogLoaded) return 0;
  const restaurants = await collectPages('/api/v1/restaurants?sortBy=name&sortDirection=ASC');
  const dishes = [];
  let failed = 0;
  for (let offset = 0; offset < restaurants.length; offset += 6) {
    await Promise.all(restaurants.slice(offset, offset + 6).map(async restaurant => {
      try {
        const menu = await collectPages(`/api/v1/restaurants/${restaurant.id}/menu`);
        dishes.push(...menu.map(item => ({item, restaurant})));
      } catch { failed++; }
    }));
  }
  const uniqueDishes = new Map();
  for (const entry of dishes) {
    if (entry.item.available === false) continue;
    if (entry.item.id !== undefined && entry.item.id !== null && !uniqueDishes.has(String(entry.item.id))) {
      uniqueDishes.set(String(entry.item.id), entry);
    }
  }
  dishCatalog = [...uniqueDishes.values()]
    .sort((a, b) => a.item.name.localeCompare(b.item.name) || a.restaurant.name.localeCompare(b.restaurant.name));
  dishCatalogLoaded = failed === 0;
  return failed;
}

function dishPhoto(item, large = false) {
  const localDishImages = {
    1: 'paneer-tikka.jpg',
    2: 'chicken-tikka.jpg',
    4: 'veg-spring-rolls.jpg',
    5: 'tandoori-mushroom.jpg',
    6: 'paneer-butter-masala.jpg',
    7: 'butter-chicken.jpg',
    8: 'chicken-biryani.jpg',
    9: 'veg-biryani.jpg',
    10: 'garlic-naan.jpg',
    11: 'gulab-jamun.jpg'
  };
  const savedUpload = String(item.imageUrl || '').trim();
  const uploadedImage = savedUpload.startsWith('/uploads/food/');
  const localImage = localDishImages[String(item.id)];
  const url = uploadedImage ? savedUpload : localImage ? `/images/${localImage}` : savedUpload;
  // Accept ordinary web URLs and local resource paths. Missing images use a branded surface.
  const valid = /^(https?:\/\/|\/(?!\/))[^\s]+$/i.test(url);
  return `<span class="dish-photo ${large ? 'dish-photo-large' : ''}"><span class="dish-placeholder" aria-hidden="true"><b>F</b><small>MEALISTA</small></span>${valid ? `<img src="${esc(url)}" alt="${esc(item.name)}" loading="${large ? 'eager' : 'lazy'}" onerror="handleImageError(this)">` : ''}</span>`;
}

async function dishDiscovery(target, { presentationOnly = false } = {}) {
  let failed;
  try {
    failed = await loadDishCatalog();
  } catch {
    target.innerHTML = '<section class="empty" role="status"><strong>Food discovery is temporarily unavailable</strong><p>We couldn’t load the restaurant catalog. Please try again shortly.</p><button class="button secondary" data-action="dish-refresh">Retry discovery</button></section>';
    return;
  }
  const categories = [...new Set(dishCatalog.map(d => d.item.categoryName).filter(Boolean))].sort();
  const search = session.dishSearch || '';
  const category = session.dishCategory || '';
  const visible = dishCatalog.filter(({item, restaurant}) =>
    (!category || item.categoryName === category) &&
    (!search || [item.name, item.description, item.categoryName, restaurant.name, restaurant.cuisine].some(v => String(v || '').toLowerCase().includes(search.toLowerCase()))));
  const size = 24, pages = Math.max(1, Math.ceil(visible.length / size));
  session.dishPage = Math.min(session.dishPage || 0, pages - 1);
  target.innerHTML = `<section class="dish-discovery">
    <header class="dish-toolbar"><div class="discovery-brand"><span class="discovery-brand-icon">F</span><span>MEALISTA</span></div>
    <form id="dish-search-form" class="discovery-search"><label class="sr-only" for="dish-search">Search dishes</label><input id="dish-search" type="search" placeholder="Search dishes, cuisines or kitchens" value="${esc(search)}"><button class="search-submit" type="submit" aria-label="Search">→</button></form>
    <button class="button secondary customer-toolbar-icon" data-action="view" data-view="orders" aria-label="Orders" title="Orders">${customerIcon('orders')}<span class="sr-only">Orders</span></button><button class="button secondary customer-toolbar-icon" data-action="view" data-view="account" aria-label="Account" title="Account">${customerIcon('account')}<span class="sr-only">Account</span></button><button class="button customer-toolbar-icon" data-action="view" data-view="cart" aria-label="Cart" title="Cart">${customerIcon('cart')}<span class="sr-only">Cart</span></button></header>
    <section class="dish-hero"><div><span class="eyebrow">MEALISTA · Good Food. Great Moments.</span><h1>Find your next favourite.</h1><p>Explore food from approved kitchens.</p></div>${dishCatalog.find(d => d.item.imageUrl) ? (() => { const featured = dishCatalog.find(d => d.item.imageUrl); return `<button class="dish-hero-feature" data-action="dish-open" data-id="${featured.item.id}" data-restaurant="${featured.restaurant.id}">${dishPhoto(featured.item)}<span>${esc(featured.item.name)}</span></button>`; })() : '<div class="dish-hero-mark" aria-hidden="true">✳</div>'}</section>
    <section class="dish-list"><div class="page-heading"><div><span class="eyebrow">Explore the menu</span><h2>Discover dishes</h2></div><span class="subtle">${visible.length} available dishes</span></div>
    <nav class="dish-categories" aria-label="Dish categories"><button class="filter-chip ${!category ? 'active' : ''}" data-action="dish-category" data-value="">All dishes</button>${categories.map(c => `<button class="filter-chip ${category === c ? 'active' : ''}" data-action="dish-category" data-value="${esc(c)}">${esc(c)}</button>`).join('')}</nav>
    ${failed ? '<p class="notice warning">Some kitchen menus could not be loaded. Please try again to see the full catalog. <button class="button secondary small" data-action="dish-refresh">Retry</button></p>' : ''}
    <div class="dish-grid">${visible.slice(session.dishPage * size, (session.dishPage + 1) * size).map(({item, restaurant}) => `<article class="dish-card"><button class="dish-photo-link" aria-label="View ${esc(item.name)}" data-action="dish-open" data-id="${item.id}" data-restaurant="${restaurant.id}">${dishPhoto(item)}</button><div class="dish-card-body"><span class="dish-type ${item.vegetarian ? 'dish-type-vegetarian' : 'dish-type-non-vegetarian'}">${item.vegetarian ? 'Vegetarian' : 'Non-vegetarian'} · Available</span><button class="dish-title" data-action="dish-open" data-id="${item.id}" data-restaurant="${restaurant.id}">${esc(item.name)}</button><p>By ${esc(restaurant.name)}</p><div class="dish-card-footer"><strong>${money(item.price)}</strong><button class="button small" data-action="add-cart" data-id="${item.id}">Add</button></div></div></article>`).join('')}</div>
    ${!visible.length && !failed ? '<div class="empty"><strong>No matching dishes</strong>Try another search or category.</div>' : ''}
    <div class="catalog-pagination"><button class="button secondary" data-action="dish-page" data-page="${session.dishPage - 1}" ${session.dishPage === 0 ? 'disabled' : ''}>Previous</button><span>Page ${session.dishPage + 1} of ${pages}</span><button class="button secondary" data-action="dish-page" data-page="${session.dishPage + 1}" ${session.dishPage + 1 >= pages ? 'disabled' : ''}>Next</button><button class="button secondary" data-action="dish-refresh">Refresh</button></div></section></section>`;
  if (presentationOnly) return;
}

// Standalone discovery presentation. Its controls stay local to this view.
async function showGuestDiscovery() {
  root.innerHTML = '<div id="view-content"><div class="loading-card"><span class="spinner"></span><span>Loading dishes…</span></div></div>';
  const target = root.querySelector('#view-content');

  async function showCatalog() {
    await dishDiscovery(target, { presentationOnly: true });
    let toolbar = target.querySelector('.dish-toolbar');
    if (!toolbar) {
      target.insertAdjacentHTML('afterbegin', '<header class="dish-toolbar"><div class="discovery-brand"><span class="discovery-brand-icon">F</span><span>MEALISTA</span></div></header>');
      toolbar = target.querySelector('.dish-toolbar');
    }
    if (toolbar) {
      toolbar.querySelectorAll('[data-view]').forEach(button => button.remove());
      toolbar.insertAdjacentHTML('beforeend', '<button class="button secondary" type="button" data-guest-entry="signin">Sign In</button><button class="button" type="button" data-guest-entry="register">Create Account</button>');
    }
    target.querySelectorAll('[data-action="add-cart"]').forEach(button => {
      button.textContent = 'Add to Cart';
      button.setAttribute('aria-label', 'Sign in to add this dish to your cart');
    });
  }

  target.addEventListener('click', async event => {
    const button = event.target.closest('button');
    if (!button) return;
    if (button.dataset.guestEntry) {
      event.stopPropagation();
      renderAuth(button.dataset.guestEntry === 'register');
      return;
    }
    const action = button.dataset.action;
    if (!action) return;
    event.stopPropagation();
    if (action === 'dish-category') {
      session.dishCategory = button.dataset.value || '';
      session.dishPage = 0;
    } else if (action === 'dish-page') {
      session.dishPage = Math.max(0, Number(button.dataset.page) || 0);
    } else if (action === 'dish-refresh') {
      dishCatalogLoaded = false;
      session.dishPage = 0;
    } else if (action === 'dish-open') {
      dishSelection = dishCatalog.find(d => String(d.item.id) === button.dataset.id && String(d.restaurant.id) === button.dataset.restaurant) || null;
      await dishDetail(target);
      const addButton = target.querySelector('[data-action="dish-add"]');
      if (addButton) addButton.textContent = 'Add to Cart';
      return;
    } else if (action === 'add-cart' || action === 'dish-add') {
      openGuestSigninPrompt();
      return;
    } else if (action !== 'view' || button.dataset.view !== 'catalog') {
      return;
    }
    await showCatalog();
  });
  target.addEventListener('submit', async event => {
    if (event.target.id !== 'dish-search-form') return;
    event.preventDefault();
    event.stopPropagation();
    session.dishSearch = target.querySelector('#dish-search')?.value.trim() || '';
    session.dishPage = 0;
    await showCatalog();
  });
  await showCatalog();
}

async function dishDetail(target) {
  const {item, restaurant} = dishSelection || {};
  if (!item || !restaurant) { target.innerHTML = '<div class="empty">Dish unavailable. Return to discovery.</div><button class="button" data-action="view" data-view="catalog">Discover</button>'; return; }
  const others = dishCatalog.filter(d => d.restaurant.id === restaurant.id && d.item.id !== item.id);
  target.innerHTML = `<section class="dish-detail"><button class="button secondary" data-action="view" data-view="catalog">Back to dishes</button>
    <div class="dish-detail-layout"><article class="dish-detail-card">${dishPhoto(item, true)}<div class="dish-detail-copy"><span class="dish-type ${item.vegetarian ? 'dish-type-vegetarian' : 'dish-type-non-vegetarian'}">${item.vegetarian ? 'Vegetarian' : 'Non-vegetarian'} · Available</span><h1>${esc(item.name)}</h1><p>${esc(item.description || 'No description available.')}</p><p>${esc(item.categoryName || '')} · ${esc(item.preparationTimeMinutes)} min preparation</p><strong>${money(item.price)}</strong><div class="actions"><label>Quantity <input id="dish-quantity" type="number" min="1" max="20" step="1" value="1"></label><button class="button" data-action="dish-add">Add to cart</button></div></div></article>
    <aside class="dish-shop"><span class="eyebrow">From this kitchen</span><h2>${esc(restaurant.name)}</h2><p>${esc(restaurant.cuisine || '')}</p><p>${esc(restaurant.locationName || restaurant.city || '')}</p><p>Approved kitchen</p><h3>More dishes</h3>
    ${others.length ? others.map(d => `<button class="dish-shop-item" data-action="dish-open" data-id="${d.item.id}" data-restaurant="${restaurant.id}"><span class="dish-shop-thumb">${dishPhoto(d.item)}</span><span class="dish-shop-copy"><strong>${esc(d.item.name)}</strong><small>${esc(d.item.categoryName || 'From this menu')}</small></span><span>${money(d.item.price)}</span></button>`).join('') : '<p>No other dishes available.</p>'}</aside></div></section>`;
}

async function customerCheckoutView(target) {
  const cart = await request('/api/v1/cart');
  const items = cart?.items || [];
  const cartItems = items.map(i => `<article class="cart-item-card"><div class="cart-item-photo">${dishPhoto({ id: i.foodItemId, imageUrl: i.imageUrl, name: i.name })}</div><div class="cart-item-info"><div class="cart-item-title"><div><h3>${esc(i.name)}</h3><small>${money(i.unitPrice)} per item</small></div>${i.available ? '<span class="tag">Available</span>' : '<span class="tag warn">Unavailable</span>'}</div><div class="cart-item-controls"><div class="cart-quantity" aria-label="Quantity controls"><button class="button outline small" aria-label="Decrease quantity" data-action="quantity" data-id="${i.foodItemId}" data-quantity="${Math.max(1, i.quantity - 1)}" ${i.quantity <= 1 ? 'disabled' : ''}>−</button><strong aria-label="Quantity">${i.quantity}</strong><button class="button outline small" aria-label="Increase quantity" data-action="quantity" data-id="${i.foodItemId}" data-quantity="${Math.min(20, i.quantity + 1)}" ${i.quantity >= 20 ? 'disabled' : ''}>+</button></div><button class="button danger small" data-action="remove-cart" data-id="${i.foodItemId}">Remove</button></div></div></article>`).join('');
  if (!session.checkoutStage) {
    target.innerHTML = `<div class="cart-page"><div class="cart-page-heading"><div><span class="eyebrow">Your MEALISTA cart</span><h1>Review your picks</h1><p>Adjust quantities before choosing a delivery address.</p></div><button class="button secondary" data-action="view" data-view="catalog">Discover more food</button></div><div class="cart-layout"><section class="cart-items-panel"><div class="cart-panel-heading"><div><h2>Your items</h2><span>${esc(cart?.totalItemCount || 0)} ${cart?.totalItemCount === 1 ? 'item' : 'items'}</span></div></div>${items.length ? `<div class="cart-item-list">${cartItems}</div>` : '<div class="cart-empty"><span class="cart-empty-icon" aria-hidden="true">♡</span><h3>Your cart is empty</h3><p>Find something delicious to get started.</p><button class="button" data-action="view" data-view="catalog">Discover food</button></div>'}</section><aside class="cart-summary-card"><span class="eyebrow">Order summary</span><h2>Today’s order</h2><div class="cart-summary-line"><span>Items</span><strong>${esc(cart?.totalItemCount || 0)}</strong></div><div class="cart-summary-line cart-subtotal-line"><span>Subtotal</span><strong>${money(cart?.subtotal ?? 0)}</strong></div><p class="cart-summary-note">The server calculates the final order total during checkout.</p><button class="button cart-checkout-button" data-action="checkout-start" ${items.length ? '' : 'disabled'}>Continue to checkout <span aria-hidden="true">→</span></button><button class="button outline cart-keep-shopping" data-action="view" data-view="catalog">Keep browsing</button></aside></div></div>`;
    return;
  }
  const [addresses, demoEnabled] = await Promise.all([
    request('/api/v1/customers/me/addresses'),
    request('/api/v1/payments/demo-availability').then(enabled => enabled === true).catch(() => false)
  ]);
  if (!addresses.some(address => String(address.id) === String(session.addressId))) {
    session.addressId = addresses.find(address => address.defaultAddress)?.id ?? addresses[0]?.id ?? null;
  }
  const addressOptions = addresses.map(address => `<option value="${address.id}" ${String(address.id) === String(session.addressId) ? 'selected' : ''}>${esc(address.label)} · ${esc(address.line1)} · ${esc(address.city)}</option>`).join('');
  const paymentNotice = demoEnabled
    ? '<div class="notice warning"><strong>Demo payment only.</strong> The server controls the simulated outcome. No real money is collected and no payment credentials are requested.</div>'
    : '<div class="notice warning"><strong>Demo checkout is unavailable.</strong> This environment does not expose simulated payment controls.</div>';
  const checkoutForm = items.length && demoEnabled
    ? `<form id="checkout-form"><button class="button" type="submit" ${addresses.length ? '' : 'disabled'}>Place demo order · ${money(cart.subtotal)}</button><div id="checkout-error" class="error-box" hidden></div></form>`
    : '';
  target.innerHTML = `<div class="checkout-page"><div class="checkout-page-heading"><div><span class="eyebrow">Checkout</span><h1>Delivery details</h1><p>Choose where to deliver your order and review the simulated payment option.</p></div><button class="button outline" data-action="checkout-back">← Back to cart</button></div><div class="checkout-layout"><section class="checkout-address-panel"><div class="section-head"><div><span class="eyebrow">Step 1</span><h2>Delivery address</h2></div><span class="tag">Private to your account</span></div>${addresses.length ? `<div class="field"><label for="checkout-address">Choose a saved address</label><select id="checkout-address" ${items.length ? '' : 'disabled'}>${addressOptions}</select></div>` : '<p class="subtle">No saved addresses yet. Add one below to continue.</p>'}<hr><h3>Add a delivery address</h3><form id="address-form"><div class="field"><label for="address-label">Label</label><input id="address-label" name="label" maxlength="32" required placeholder="Home"></div><div class="field"><label for="address-line1">Address</label><input id="address-line1" name="line1" maxlength="190" required autocomplete="street-address"></div><div class="field"><label for="address-line2">Apartment / landmark (optional)</label><input id="address-line2" name="line2" maxlength="190"></div><div class="field"><label for="address-city">City</label><input id="address-city" name="city" maxlength="80" required autocomplete="address-level2"></div><div class="field"><label for="address-pincode">Postal code</label><input id="address-pincode" name="pincode" maxlength="12" required autocomplete="postal-code"></div><div id="address-error" class="error-box" hidden></div><button class="button secondary" type="submit">Save address</button></form></section><aside class="checkout-summary-card"><span class="eyebrow">Step 2</span><h2>Order summary</h2>${items.length ? `<div class="checkout-summary-items">${items.map(i => `<div><span>${esc(i.quantity)} × ${esc(i.name)}</span><strong>${money(i.unitPrice * i.quantity)}</strong></div>`).join('')}</div>` : '<div class="empty"><strong>Your cart is empty</strong>Return to discovery to add food.</div>'}<div class="cart-summary-line cart-subtotal-line"><span>Current server subtotal</span><strong>${money(cart?.subtotal ?? 0)}</strong></div>${paymentNotice}${checkoutForm}</aside></div></div>`;
  const selectedAddress = addresses.find(address => String(address.id) === String(session.addressId));
  if (selectedAddress) {
    const addressSelect = target.querySelector('#checkout-address')?.closest('.field');
    addressSelect?.insertAdjacentHTML('afterend', `<form id="address-coordinates-form" class="coordinate-form" data-address-id="${esc(selectedAddress.id)}"><p>${selectedAddress.latitude != null && selectedAddress.longitude != null ? 'Coordinates configured for this address.' : 'Coordinates not configured. Address text is not geocoded.'}</p><label>Latitude<input name="latitude" type="number" min="-90" max="90" step="0.000001" value="${esc(selectedAddress.latitude ?? '')}" required></label><label>Longitude<input name="longitude" type="number" min="-180" max="180" step="0.000001" value="${esc(selectedAddress.longitude ?? '')}" required></label><button class="button outline small" type="submit">Save selected address coordinates</button><p data-feedback role="status" hidden></p></form>`);
  }
  const addressForm = target.querySelector('#address-form');
  addressForm?.querySelector('#address-error')?.insertAdjacentHTML('beforebegin', '<div class="coordinate-form"><small>Optional coordinates (enter both, or leave both blank). No automatic geocoding.</small><label>Latitude<input name="latitude" type="number" min="-90" max="90" step="0.000001"></label><label>Longitude<input name="longitude" type="number" min="-180" max="180" step="0.000001"></label></div>');
}
function orderCard(order, restaurant = false) {
  if (restaurant) {
    const status = String(order.status || 'UNKNOWN').replaceAll('_', ' ');
    const paymentLabel = order.paymentMethod === 'DEMO' ? `SIMULATED DEMO · ${order.paymentStatus || 'unknown'} · no real money collected` : `Cash on delivery · ${order.paymentStatus || 'unknown'}`;
    return `<article class="card order-card"><div class="card-top"><div><span class="eyebrow">MEALISTA order</span><h2>${esc(order.orderNumber || order.id)}</h2></div><span class="tag">${esc(status)}</span></div><p>${esc(order.items?.map(i => `${i.quantity} × ${i.name}`).join(' · ') || 'Order items')}</p><p>Payment: ${esc(paymentLabel)}</p><p>${esc(order.placedAt || '')}</p><div class="price">${money(order.total)}</div><div class="actions">${restaurantActions(order)}</div></article>`;
  }
  const status = orderStatusMeta(order.status);
  const paymentLabel = order.paymentMethod === 'DEMO' ? `SIMULATED DEMO · ${order.paymentStatus || 'unknown'} · no real money collected` : `Cash on delivery · ${order.paymentStatus || 'unknown'}`;
  return `<article class="card order-card"><div class="order-card-heading"><div class="order-card-reference"><span class="eyebrow">MEALISTA order</span>${orderReferenceMarkup(order, true)}</div><span class="order-status-tag" data-order-status="${esc(status.value)}">${esc(status.label)}</span></div><p class="order-card-items">${esc(order.items?.map(i => `${i.quantity} × ${i.name}`).join(' · ') || 'Order items')}</p><p class="order-card-payment">Payment: ${esc(paymentLabel)}</p><p class="order-card-date">Placed ${esc(formatDateTime(order.placedAt))}</p><div class="order-card-bottom"><div class="price">${money(order.total)}</div><button class="button secondary" data-action="order-detail" data-id="${esc(order.id)}">Order details</button></div></article>`;
}
function restaurantActions(o) {
  const id = o.id; const s = o.status;
  if (s === 'PLACED') return `<button class="button small" data-action="order-state" data-id="${id}" data-state="confirm">Confirm</button><button class="button danger small" data-action="order-state" data-id="${id}" data-state="reject">Reject</button>`;
  if (s === 'CONFIRMED') return `<button class="button small" data-action="order-state" data-id="${id}" data-state="preparing">Start preparing</button>`;
  if (s === 'PREPARING') return `<button class="button small" data-action="order-state" data-id="${id}" data-state="ready">Ready for pickup</button>`;
  if (s === 'READY_FOR_PICKUP') return `<button class="button outline small" data-action="offer" data-id="${id}">Create delivery offer</button>`;
  return '';
}

async function restaurantView(target) {
  const [profile, page, menuPage, categories] = await Promise.all([
    request('/api/v1/restaurants/me'), request('/api/v1/restaurants/me/orders?page=0&size=50'),
    request('/api/v1/restaurants/me/menu?page=0&size=100'), request('/api/v1/menu/categories')
  ]);
  const orders = page?.content || [], items = menuPage?.content || [], cats = categories || [];
  if (session.view === 'restaurant-order-detail') {
    const order = orders.find(o => String(o.id) === String(session.restaurantOrderId));
    target.innerHTML = order ? `<section class="panel"><button class="button secondary" data-action="view" data-view="restaurant-orders">Back to orders</button><h2>${esc(order.orderNumber || `Order ${order.id}`)}</h2><span class="tag">${esc(order.status)}</span><p>Placed ${esc(order.placedAt || '—')}</p><h3>Items</h3>${(order.items || []).map(i => `<p>${esc(i.quantity)} × ${esc(i.name)} · ${money(i.unitPrice)} · ${money(i.lineTotal)}${i.notes ? ` · ${esc(i.notes)}` : ''}</p>`).join('')}<p>Subtotal ${money(order.subtotal)} · Delivery ${money(order.deliveryFee)} · Tax ${money(order.tax)} · Discount ${money(order.discount)}</p><h3>Total ${money(order.total)}</h3><p>Payment ${esc(order.paymentMethod)} · ${esc(order.paymentStatus)}</p><p>Delivery address: ${esc(order.addressSnapshot?.line1 || 'Not provided')} ${esc(order.addressSnapshot?.city || '')}</p><div class="actions">${restaurantActions(order)}</div></section>` : '<div class="empty">Order details are unavailable in the current order list.</div>';
    return;
  }
  if (session.view === 'restaurant-profile') {
    const configured = profile.latitude != null && profile.longitude != null;
    target.innerHTML = `<section class="panel restaurant-profile-panel"><span class="tag">${esc(profile.status)}</span><h2>${esc(profile.name)}</h2><p>${esc(profile.description || '')}</p><p>${esc(profile.cuisine || '')} · ${esc(profile.city || '')}</p><p>${esc(profile.addressLine || '')}</p><p>${esc(profile.phone || 'Phone unavailable')}</p><p>Hours ${esc(profile.openingTime || '—')}–${esc(profile.closingTime || '—')}</p><p>Rating ${esc(profile.ratingAverage ?? '—')} (${esc(profile.ratingCount)} reviews)</p><section class="restaurant-location-editor"><div><strong>Delivery location</strong><span class="tag ${configured ? '' : 'warn'}">${configured ? 'Coordinates configured' : 'Coordinates not configured'}</span></div>${configured ? `<small>Current: ${esc(profile.latitude)}, ${esc(profile.longitude)}</small>` : '<small>Enter coordinates to enable road-route calculations. The address text is not geocoded.</small>'}<form id="restaurant-location-form" class="coordinate-form"><label>Latitude<input name="latitude" type="number" min="-90" max="90" step="0.000001" value="${configured ? esc(profile.latitude) : ''}" required></label><label>Longitude<input name="longitude" type="number" min="-180" max="180" step="0.000001" value="${configured ? esc(profile.longitude) : ''}" required></label><button class="button secondary small" type="submit">Save restaurant coordinates</button><p data-feedback role="status" hidden></p></form></section></section>`; return;
  }
  if (session.view === 'restaurant-menu') {
    target.innerHTML = `<section class="panel restaurant-menu-panel"><div class="section-head"><div><span class="eyebrow">Kitchen catalogue</span><h2>Menu management</h2></div><button class="button" data-action="menu-new">Add menu item</button></div><div class="restaurant-menu-grid">${items.length ? items.map(i => `<article class="card">${dishPhoto(i)}<h3>${esc(i.name)}</h3><p>${esc(i.description || '')}</p><p>${esc(i.categoryName)} · ${money(i.price)} · ${i.vegetarian ? 'Vegetarian' : 'Kitchen pick'}</p><div class="restaurant-item-meta"><span class="tag ${i.available ? '' : 'warn'}">${i.available ? 'Available' : 'Unavailable'}</span><span>${i.preparationTimeMinutes} min preparation</span></div><button class="button secondary small" data-action="menu-edit" data-id="${i.id}">Edit</button><button class="button secondary small" data-action="menu-availability" data-id="${i.id}" data-value="${!i.available}">${i.available ? 'Pause item' : 'Make available'}</button><label class="restaurant-stock">Stock <input type="number" min="0" step="1" name="stockQuantity" value="${i.stockQuantity}"><button class="button secondary small" data-action="menu-stock" data-id="${i.id}" data-value="${i.stockQuantity}">Update stock</button></label><button class="button danger small" data-action="menu-delete" data-id="${i.id}">Delete</button></article>`).join('') : '<div class="empty">No menu items yet.</div>'}</div></section><section id="menu-editor" class="panel" hidden></section>`;
    target.dataset.categories = JSON.stringify(cats); target.dataset.items = JSON.stringify(items); return;
  }
  const filtered = session.view === 'restaurant-kitchen' ? orders.filter(o => ['CONFIRMED','PREPARING','READY_FOR_PICKUP'].includes(o.status)) : session.view === 'restaurant-delivery' ? orders.filter(o => ['READY_FOR_PICKUP','ASSIGNED'].includes(o.status)) : orders;
  if (session.view === 'restaurant-overview') target.innerHTML = `<section class="panel restaurant-overview-panel"><span class="eyebrow">Restaurant overview</span><h2>${esc(profile.name)}</h2><span class="tag">${esc(profile.status)}</span><p>${esc(profile.cuisine)} · ${esc(profile.city)}</p><div class="restaurant-summary">${['PLACED','CONFIRMED','PREPARING','READY_FOR_PICKUP'].map(s => `<article class="card"><b>${orders.filter(o => o.status === s).length}</b><span>${s.replaceAll('_',' ')}</span></article>`).join('')}</div><div class="actions"><button class="button" data-action="view" data-view="restaurant-orders">Review orders</button><button class="button secondary" data-action="view" data-view="restaurant-menu">Manage menu</button></div></section>`;
  else target.innerHTML = `<section class="panel restaurant-operations-panel"><div class="section-head"><div><span class="eyebrow">MEALISTA operations</span><h2>${session.view === 'restaurant-kitchen' ? 'Kitchen workflow' : session.view === 'restaurant-delivery' ? 'Delivery handoff' : 'Orders'}</h2></div><button class="button secondary" data-action="reload">Refresh</button></div>${session.view === 'restaurant-delivery' ? '<p>Offer a ready order using a delivery partner ID supplied by your organization. Partner discovery and offer history are not available.</p>' : ''}${filtered.length ? `<div class="restaurant-order-grid">${filtered.map(o => `<div class="restaurant-order-entry">${orderCard(o, true)}<button class="button secondary small" data-action="restaurant-order-detail" data-id="${o.id}">Order details</button>${session.view === 'restaurant-delivery' && ['READY_FOR_PICKUP','ASSIGNED'].includes(o.status) ? `<label>Delivery partner ID <input type="number" min="1" data-partner-for="${o.id}"></label><button class="button small" data-action="restaurant-offer" data-id="${o.id}">Create offer</button>` : ''}</div>`).join('')}</div>` : '<div class="empty">No matching orders.</div>'}</section>`;
}

function openMenuEditor(id) {
  const target = document.querySelector('#view-content');
  const editor = document.querySelector('#menu-editor');
  const categories = JSON.parse(target.dataset.categories || '[]');
  const item = JSON.parse(target.dataset.items || '[]').find(i => String(i.id) === String(id));
  if (id && !item) return notify('Menu item unavailable. Refresh and retry.', true);
  editor.hidden = false;
  editor.innerHTML = `<div class="section-head"><h2>${item ? 'Edit menu item' : 'Add menu item'}</h2></div>
    <form id="restaurant-menu-form" data-id="${item?.id || ''}" class="restaurant-editor">
    <label>Item name<input name="name" required maxlength="150" value="${esc(item?.name || '')}"></label>
    <label>Category<select name="categoryId" required><option value="">Choose a category</option>${categories.map(c => `<option value="${c.id}" ${item?.categoryId === c.id ? 'selected' : ''}>${esc(c.name)}</option>`).join('')}</select></label>
    <label class="editor-wide">Description<textarea name="description" maxlength="500">${esc(item?.description || '')}</textarea></label>
    <label>Price (₹)<input name="price" type="number" min="0" max="99999999.99" step="0.01" required value="${esc(item?.price ?? '')}"></label>
    <label>Food type<select name="vegetarian" required><option value="">Choose food type</option><option value="true" ${item?.vegetarian === true ? 'selected' : ''}>Vegetarian</option><option value="false" ${item?.vegetarian === false ? 'selected' : ''}>Non-vegetarian</option></select></label>
    <label>Preparation time (minutes)<input name="preparationTimeMinutes" type="number" min="1" step="1" required value="${esc(item?.preparationTimeMinutes ?? '')}"></label>
    ${item ? '' : '<label>Stock quantity<input name="stockQuantity" type="number" min="0" step="1" required value="0"></label>'}
    <label class="editor-wide">Image URL (optional)<input name="imageUrl" type="url" maxlength="500" value="${esc(item?.imageUrl || '')}"></label>
    <div class="menu-image-upload editor-wide"><label for="menu-food-image">Upload Food Image</label><input id="menu-food-image" name="foodImage" type="file" accept=".jpg,.jpeg,.png,.webp,image/jpeg,image/png,image/webp"><small>JPG, JPEG, PNG or WEBP · maximum 5 MB. A new upload takes priority over the URL.</small><div class="menu-image-preview" data-image-preview ${item?.imageUrl ? '' : 'hidden'}><img data-image-preview-img src="${esc(item?.imageUrl || '')}" alt="${esc(item?.name || 'Food image preview')}" onerror="handleImageError(this)"><div><strong data-image-preview-name>${item?.imageUrl ? 'Current image' : ''}</strong><button class="button outline small" type="button" data-action="menu-image-remove">Remove selected upload</button></div></div><p class="menu-image-feedback" data-image-feedback role="status" hidden></p></div>
    <p class="editor-wide subtle">${item ? 'Use Update stock on the item card to change stock.' : 'Choose a file or enter an image URL.'}</p>
    <div id="menu-form-error" class="error-box editor-wide" hidden></div>
    <div class="actions editor-wide"><button class="button" type="submit">Save item</button><button class="button secondary" type="button" data-action="menu-cancel">Cancel</button></div></form>`;
  editor.scrollIntoView({behavior: 'smooth', block: 'start'});
  editor.querySelector('input')?.focus();
}

// Offer-list progress is limited to the assignment status returned by the API.
function deliveryProgress(status) {
  const steps = ['Offered', 'Accepted', 'Picked up'];
  const current = { ASSIGNED: 0, ACCEPTED: 1, PICKED_UP: 2, COMPLETED: 2 }[status];
  if (current === undefined) return '';
  return `<ol class="delivery-progress" aria-label="Assignment progress">${steps.map((label, index) =>
    `<li class="${index < current ? 'complete' : index === current ? 'current' : 'pending'}" ${index === current ? 'aria-current="step"' : ''}><span aria-hidden="true">${index + 1}</span>${label}</li>`).join('')}</ol>`;
}

function deliverySimulationControls(offer) {
  if (!['ACCEPTED', 'PICKED_UP'].includes(offer.status)) return '';
  const state = deliverySimulationStates.get(String(offer.assignmentId));
  const stateText = state ? `${state.status} · ${state.progressPercent}% · ${state.coordinate ? `${Number(state.coordinate.latitude).toFixed(5)}, ${Number(state.coordinate.longitude).toFixed(5)}` : 'Position unavailable'}` : 'Not started';
  const command = !state ? 'start' : state.status === 'PAUSED' ? 'resume' : 'pause';
  const label = command === 'start' ? 'Start simulated movement' : command === 'resume' ? 'Resume movement' : 'Pause movement';
  return `<section class="delivery-simulation" data-simulation-panel="${esc(offer.assignmentId)}"><span class="simulation-label">SIMULATED GPS · demonstration only</span><p data-simulation-status>${esc(stateText)}</p><div class="actions">${state?.status === 'ARRIVED' ? '' : `<button class="button small" data-action="simulation" data-id="${esc(offer.assignmentId)}" data-command="${command}">${label}</button>`}${state ? `<button class="button secondary small" data-action="simulation" data-id="${esc(offer.assignmentId)}" data-command="stop">Stop simulation</button>` : ''}</div></section>`;
}

function activeSimulationSection(assignments) {
  if (!assignments.length) return '';
  return `<section class="active-simulation-section"><div class="section-head"><h2>Accepted delivery movement</h2></div><div class="delivery-card-grid">${assignments.map(item => `<article class="card delivery-offer-card"><div class="card-top"><h3>Order ${esc(item.orderId)}</h3><span class="tag">${esc(item.status)}</span></div><p>Assignment ${esc(item.assignmentId)}</p>${deliverySimulationControls(item)}</article>`).join('')}</div></section>`;
}

async function hydrateDeliverySimulations(offers) {
  for (const offer of offers.filter(item => ['ACCEPTED', 'PICKED_UP'].includes(item.status))) {
    try {
      const state = await request(`/api/v1/delivery-partners/me/assignments/${encodeURIComponent(offer.assignmentId)}/simulation`);
      deliverySimulationStates.set(String(offer.assignmentId), state);
      const panel = document.querySelector(`[data-simulation-panel="${CSS.escape(String(offer.assignmentId))}"]`);
      if (panel) panel.outerHTML = deliverySimulationControls(offer);
    } catch { /* A stopped or profile-disabled simulation has no status to restore. */ }
  }
}

async function deliveryView(target) {
  const presence = await request('/api/v1/delivery-partners/me/presence');
  const presencePanel = `<section class="card delivery-presence-panel"><div class="delivery-presence-summary"><div><span class="eyebrow">Delivery partner status</span><h2>${esc(presence.profileStatus)} · ${presence.available ? 'Online' : 'Offline'}</h2><p>${presence.profileStatus !== 'APPROVED' ? 'An administrator must approve your profile before location and availability can be set.' : presence.locationFresh ? 'Location is current and eligible for dispatch.' : 'Update your location before going online.'}</p></div><button class="button ${presence.available ? 'secondary' : ''}" data-action="delivery-availability" data-value="${!presence.available}" ${!presence.available && (presence.profileStatus !== 'APPROVED' || !presence.locationFresh) ? 'disabled title="An approved profile and a current location are required"' : ''}>${presence.available ? 'Go offline' : 'Go online'}</button></div><form id="delivery-location-form" class="delivery-location-form"><label>Latitude<input name="latitude" type="number" min="-90" max="90" step="0.000001" required value="${presence.latitude ?? ''}" ${presence.profileStatus !== 'APPROVED' ? 'disabled' : ''}></label><label>Longitude<input name="longitude" type="number" min="-180" max="180" step="0.000001" required value="${presence.longitude ?? ''}" ${presence.profileStatus !== 'APPROVED' ? 'disabled' : ''}></label><button class="button outline small" type="submit" ${presence.profileStatus !== 'APPROVED' ? 'disabled' : ''}>Update location</button><p class="delivery-location-feedback" data-feedback role="status" hidden></p></form>${presence.locationUpdatedAt ? `<small class="subtle">Location updated ${esc(presence.locationUpdatedAt.replace('T', ' '))}</small>` : '<small class="subtle">No location has been recorded.</small>'}</section>`;
  if (session.view === 'offers') {
    const page = await request('/api/v1/delivery-partners/me/offers?page=0&size=50'); const offers = page?.content || [];
    let activeSimulations = [];
    try { activeSimulations = await request('/api/v1/delivery-partners/me/assignments/active') || []; } catch { /* Endpoint exists only in seedless-demo. */ }
    target.innerHTML = `${presencePanel}<div class="delivery-summary"><span class="eyebrow">Available requests</span><strong>${esc(page?.totalElements ?? offers.length)}</strong><span>Pending offers</span></div><div class="section-head delivery-section-heading"><h2>Delivery offers</h2><button class="button secondary small" data-action="reload">Refresh</button></div>${offers.length ? `<div class="delivery-card-grid">${offers.map(o => `<article class="card delivery-offer-card"><div class="card-top"><h3>Order ${esc(o.orderId)}</h3><span class="tag">${esc(o.status)}</span></div><p>Offer ${esc(o.assignmentId)} · Attempt ${esc(o.attemptNo)}</p>${o.responseDeadlineAt ? `<p class="delivery-deadline">Respond by ${esc(o.responseDeadlineAt.replace('T', ' '))}</p>` : ''}${deliveryProgress(o.status)}${deliverySimulationControls(o)}<div class="actions">${o.status === 'ASSIGNED' ? `<button class="button small" data-action="offer-decision" data-id="${o.assignmentId}" data-kind="accept">Accept</button><button class="button danger small" data-action="offer-decision" data-id="${o.assignmentId}" data-kind="decline">Decline</button>` : ''}${o.status === 'ACCEPTED' ? `<button class="button outline small" data-action="delivery-state" data-id="${o.assignmentId}" data-state="pickup">Confirm pickup</button>` : ''}${o.status === 'PICKED_UP' ? `<button class="button outline small" data-action="delivery-state" data-id="${o.assignmentId}" data-state="start-delivery">Start delivery</button><button class="button small" data-action="delivery-state" data-id="${o.assignmentId}" data-state="complete">Complete</button><button class="button danger small" data-action="delivery-fail" data-id="${o.assignmentId}">Report failure</button>` : ''}</div></article>`).join('')}</div>` : '<div class="empty"><strong>No delivery offers</strong>Offers assigned to this delivery partner appear here.</div>'}`;
    void hydrateDeliverySimulations(offers);
    target.insertAdjacentHTML('beforeend', activeSimulationSection(activeSimulations));
    void hydrateDeliverySimulations(activeSimulations); return;
  }
  const result = await request('/api/v1/delivery-partners/me/open-orders?page=0&size=50'); const orders = result?.content || result?.orders || [];
  target.innerHTML = `${presencePanel}<div class="section-head delivery-section-heading"><h2>Open orders</h2><button class="button secondary small" data-action="reload">Refresh</button></div>${orders.length ? `<div class="delivery-card-grid">${orders.map(o => `<article class="card delivery-pool-card"><h3>Eligible delivery</h3><p>${o.distanceKm == null ? 'Distance unavailable' : `${esc(o.distanceKm)} km away`}</p><div class="actions"><button class="button small" data-action="claim" data-id="${o.poolEntryId}">Claim order</button></div></article>`).join('')}</div>` : '<div class="empty"><strong>No open orders available</strong>Eligible orders appear here when released to the delivery pool.</div>'}`;
}

function adminStatusBadge(status) {
  const value = String(status || 'UNKNOWN');
  return `<span class="tag" data-status="${esc(value)}">${esc(value.replaceAll('_', ' '))}</span>`;
}

async function adminView(target) {
  if (session.view === 'all-restaurants') return adminRestaurantDirectoryView(target);
  if (session.view === 'admin-restaurant-detail') return adminRestaurantDirectoryDetailView(target);
  if (session.view === 'admin-accounts') return adminAccountsView(target);
  if (session.view === 'recovery-cases') {
    const rows = await request('/api/v1/admin/recovery-cases?page=0&size=50'); const cases = rows?.content || [];
    target.innerHTML = `<div class="admin-summary"><span class="eyebrow">Recovery queue</span><strong>${esc(rows?.totalElements ?? cases.length)}</strong><span>Recovery cases</span></div>
      <div class="section-head admin-section-heading"><h2>Recovery cases</h2><button class="button secondary small" data-action="reload">Refresh</button></div>
      ${cases.length ? `<div class="admin-card-grid">${cases.map(c => `<article class="card admin-case-card"><div class="card-top"><h3>Case ${esc(c.id)}</h3>${adminStatusBadge(c.status)}</div><p>Original order ${esc(c.originalOrderId)}</p><p>${esc(c.failureReason || 'No failure reason provided')}</p>${c.failureClassification ? `<p>Classification: ${esc(c.failureClassification.replaceAll('_', ' '))}</p>` : ''}${c.reviewOverdue ? '<span class="admin-overdue">Review overdue</span>' : ''}</article>`).join('')}</div>` : '<div class="empty"><strong>No recovery cases</strong>No cases are currently listed.</div>'}`; return;
  }
  const page = await request('/api/v1/admin/restaurants/pending?page=0&size=50'); const rows = page?.content || [];
  target.innerHTML = `<div class="admin-summary"><span class="eyebrow">Review queue</span><strong>${esc(page?.totalElements ?? rows.length)}</strong><span>Pending restaurants</span></div>
    <div class="section-head admin-section-heading"><h2>Pending restaurants</h2><button class="button secondary small" data-action="reload">Refresh</button></div>
    ${rows.length ? `<div class="admin-card-grid">${rows.map(r => `<article class="card admin-restaurant-card"><div class="card-top"><h3>${esc(r.name)}</h3>${adminStatusBadge(r.status)}</div><p>${esc(r.cuisine)} · ${esc(r.city)}</p><p>${esc(r.addressLine || '')}</p><div class="actions"><button class="button outline small" data-action="restaurant-detail" data-id="${r.id}">Inspect</button><button class="button small" data-action="restaurant-status" data-id="${r.id}" data-status="APPROVED">Approve</button><button class="button danger small" data-action="restaurant-status" data-id="${r.id}" data-status="REJECTED">Reject</button></div></article>`).join('')}</div>` : '<div class="empty"><strong>No pending applications</strong>Restaurant applications awaiting review will appear here.</div>'}`;
}

function restaurantDirectoryActions(restaurant, returnView) {
  const id = esc(restaurant.id);
  const back = `data-return-view="${esc(returnView)}"`;
  if (restaurant.status === 'PENDING') return `<button class="button small" data-action="restaurant-status" data-id="${id}" data-status="APPROVED" ${back}>Approve</button><button class="button danger small" data-action="restaurant-status" data-id="${id}" data-status="REJECTED" ${back}>Reject</button>`;
  if (restaurant.status === 'APPROVED') return `<button class="button danger small" data-action="restaurant-status" data-id="${id}" data-status="SUSPENDED" ${back}>Suspend</button><button class="button outline small" data-action="restaurant-status" data-id="${id}" data-status="CLOSED" ${back}>Close</button>`;
  return '';
}

async function adminRestaurantDirectoryView(target) {
  const params = new URLSearchParams({ page: String(session.adminRestaurantPage), size: '20' });
  if (session.adminRestaurantQuery) params.set('q', session.adminRestaurantQuery);
  if (session.adminRestaurantStatus) params.set('status', session.adminRestaurantStatus);
  const page = await request(`/api/v1/admin/restaurants?${params.toString()}`);
  const rows = page?.content || [];
  session.adminRestaurantRows = rows;
  target.innerHTML = `<div class="admin-directory-toolbar"><div><span class="eyebrow">Restaurant accounts</span><h2>All Restaurants</h2><p class="subtle">Registered restaurant profiles and their linked owner accounts.</p></div><form id="admin-restaurant-directory-search" class="admin-directory-filters"><label>Search restaurant or owner<input name="q" type="search" maxlength="190" value="${esc(session.adminRestaurantQuery)}" placeholder="Name or email"></label><label>Status<select id="admin-restaurant-directory-status" name="status"><option value="">All statuses</option>${['PENDING','APPROVED','REJECTED','SUSPENDED','CLOSED'].map(status => `<option value="${status}" ${session.adminRestaurantStatus === status ? 'selected' : ''}>${status.replaceAll('_',' ')}</option>`).join('')}</select></label><button class="button" type="submit">Search</button><button class="button secondary" type="button" data-action="admin-restaurant-clear">Clear</button></form></div>
    <div class="section-head admin-section-heading"><p class="subtle">${esc(page?.totalElements ?? rows.length)} restaurant profiles</p><button class="button secondary small" data-action="reload">Refresh</button></div>
    ${rows.length ? `<div class="admin-card-grid admin-directory-grid">${rows.map(restaurant => `<article class="card admin-directory-card"><div class="card-top"><h3>${esc(restaurant.name)}</h3>${adminStatusBadge(restaurant.status)}</div><dl><div><dt>Owner</dt><dd>${esc(restaurant.ownerName || 'Name unavailable')}</dd></div><div><dt>Owner email</dt><dd>${esc(restaurant.ownerEmail || 'Email unavailable')}</dd></div><div><dt>Contact</dt><dd>${esc(restaurant.phone || 'Not provided')}</dd></div><div><dt>Location</dt><dd>${esc([restaurant.addressLine, restaurant.city].filter(Boolean).join(', ') || 'Not provided')}</dd></div><div><dt>Registered</dt><dd>${restaurant.registeredAt ? esc(formatDateTime(restaurant.registeredAt)) : 'Not available'}</dd></div><div><dt>Restaurant ID</dt><dd>${esc(restaurant.id)}</dd></div></dl><div class="actions"><button class="button outline small" data-action="admin-restaurant-detail" data-id="${esc(restaurant.id)}">View details</button>${restaurantDirectoryActions(restaurant, 'all-restaurants')}</div></article>`).join('')}</div>` : '<div class="empty"><strong>No restaurants found</strong>Try another search or status filter.</div>'}
    <div class="catalog-pagination"><button class="button secondary" data-action="admin-restaurant-page" data-page="${Math.max(0, Number(page?.page || 0) - 1)}" ${page?.first !== false ? 'disabled' : ''}>Previous</button><span>Page ${Number(page?.page || 0) + 1} of ${Math.max(1, Number(page?.totalPages || 1))}</span><button class="button secondary" data-action="admin-restaurant-page" data-page="${Number(page?.page || 0) + 1}" ${page?.last !== false ? 'disabled' : ''}>Next</button></div>`;
}

function adminRestaurantDirectoryDetailView(target) {
  const restaurant = session.selectedAdminRestaurant;
  if (!restaurant) {
    target.innerHTML = '<div class="empty"><strong>Restaurant details unavailable</strong>Return to the directory and select a restaurant.</div><button class="button secondary" data-action="view" data-view="all-restaurants">Back to All Restaurants</button>';
    return;
  }
  target.innerHTML = `<div class="page-heading"><div><span class="eyebrow">Restaurant profile · ID ${esc(restaurant.id)}</span><h2>${esc(restaurant.name)}</h2>${adminStatusBadge(restaurant.status)}</div><button class="button secondary" data-action="view" data-view="all-restaurants">Back to All Restaurants</button></div><section class="panel admin-directory-detail"><h3>Linked restaurant owner</h3><dl><div><dt>Owner user ID</dt><dd>${esc(restaurant.ownerUserId)}</dd></div><div><dt>Name</dt><dd>${esc(restaurant.ownerName || 'Not available')}</dd></div><div><dt>Email</dt><dd>${esc(restaurant.ownerEmail || 'Not available')}</dd></div><div><dt>Restaurant contact</dt><dd>${esc(restaurant.phone || 'Not provided')}</dd></div><div><dt>Address</dt><dd>${esc(restaurant.addressLine || 'Not provided')}</dd></div><div><dt>City</dt><dd>${esc(restaurant.city || 'Not provided')}</dd></div><div><dt>Registration date</dt><dd>${restaurant.registeredAt ? esc(formatDateTime(restaurant.registeredAt)) : 'Not available'}</dd></div></dl><div class="actions">${restaurantDirectoryActions(restaurant, 'admin-restaurant-detail')}</div></section>`;
}

async function adminAccountsView(target) {
  const [page, categories] = await Promise.all([
    request('/api/v1/admin/delivery-partners/pending?page=0&size=20'),
    request('/api/v1/menu/categories')
  ]);
  const partners = page?.content || [];
  const notice = session.adminNotice;
  session.adminNotice = null;
  target.innerHTML = `${notice ? `<div class="notice admin-account-notice" role="status">${esc(notice)}</div>` : ''}
    <section class="card admin-category-card"><div><span class="eyebrow">Menu setup</span><h2>Food categories</h2><p class="subtle">Create categories before restaurant owners add menu items.</p></div><form id="admin-food-category-form" class="admin-category-form"><label>Name<input name="name" maxlength="60" required></label><label>Display order<input name="displayOrder" type="number" min="0" step="1" required value="0"></label><button class="button" type="submit">Add category</button><p class="admin-form-feedback" data-feedback role="status" hidden></p></form><div class="admin-category-list" aria-label="Existing food categories">${categories.length ? categories.map(category => `<span class="tag">${esc(category.name)} · ${esc(category.displayOrder)}</span>`).join('') : '<span class="subtle">No categories yet.</span>'}</div></section>
    <div class="section-head admin-section-heading"><div><h2>Create an operational account</h2><p class="subtle">Accounts are active for sign-in; profiles still require approval. Deliver initial passwords privately outside MEALISTA.</p></div><button class="button secondary small" data-action="reload">Refresh</button></div>
    <div class="admin-account-layout">
      <section class="card admin-account-form-card"><span class="eyebrow">Restaurant onboarding</span><h3>Create Restaurant Account</h3>
        <form id="admin-restaurant-account-form" class="admin-account-form" novalidate>
          <div class="field"><label for="admin-restaurant-owner-name">Account holder name</label><input id="admin-restaurant-owner-name" name="name" maxlength="120" required autocomplete="name"></div>
          <div class="field"><label for="admin-restaurant-owner-email">Login email</label><input id="admin-restaurant-owner-email" name="email" type="email" maxlength="190" required autocomplete="email"></div>
          <div class="field"><label for="admin-restaurant-owner-phone">Account phone</label><input id="admin-restaurant-owner-phone" name="phone" maxlength="20" required autocomplete="tel"></div>
          <div class="field"><label for="admin-restaurant-password">Initial password</label><input id="admin-restaurant-password" name="password" type="password" minlength="8" maxlength="72" required autocomplete="new-password"></div>
          <div class="field"><label for="admin-restaurant-name">Restaurant name</label><input id="admin-restaurant-name" name="restaurantName" maxlength="150" required></div>
          <div class="field"><label for="admin-restaurant-contact-phone">Restaurant contact phone</label><input id="admin-restaurant-contact-phone" name="restaurantPhone" type="tel" pattern="[+0-9() -]{7,20}" maxlength="20" required></div>
          <div class="field admin-account-field-wide"><label for="admin-restaurant-description">Description</label><textarea id="admin-restaurant-description" name="description" maxlength="500" rows="2"></textarea></div>
          <div class="field admin-account-field-wide"><label for="admin-restaurant-address">Address</label><input id="admin-restaurant-address" name="addressLine" maxlength="190" required></div>
          <div class="field"><label for="admin-restaurant-city">City</label><input id="admin-restaurant-city" name="city" maxlength="80" required></div>
          <div class="field"><label for="admin-restaurant-cuisine">Cuisine</label><input id="admin-restaurant-cuisine" name="cuisine" maxlength="80" required></div>
          <div class="field"><label for="admin-restaurant-location">Location ID (optional)</label><input id="admin-restaurant-location" name="locationId" type="number" min="1" step="1"></div>
          <div class="field"><label for="admin-restaurant-opening">Opening time (optional)</label><input id="admin-restaurant-opening" name="openingTime" type="time"></div>
          <div class="field"><label for="admin-restaurant-closing">Closing time (optional)</label><input id="admin-restaurant-closing" name="closingTime" type="time"></div>
          <p class="admin-form-feedback" data-feedback role="status" hidden></p>
          <button class="button admin-account-submit" type="submit">Create restaurant account</button>
        </form>
      </section>
      <section class="card admin-account-form-card"><span class="eyebrow">Delivery onboarding</span><h3>Create Delivery Partner Account</h3>
        <form id="admin-delivery-partner-account-form" class="admin-account-form" novalidate>
          <div class="field"><label for="admin-partner-name">Account holder name</label><input id="admin-partner-name" name="name" maxlength="120" required autocomplete="name"></div>
          <div class="field"><label for="admin-partner-email">Login email</label><input id="admin-partner-email" name="email" type="email" maxlength="190" required autocomplete="email"></div>
          <div class="field"><label for="admin-partner-phone">Phone</label><input id="admin-partner-phone" name="phone" maxlength="20" required autocomplete="tel"></div>
          <div class="field"><label for="admin-partner-password">Initial password</label><input id="admin-partner-password" name="password" type="password" minlength="8" maxlength="72" required autocomplete="new-password"></div>
          <div class="field"><label for="admin-partner-vehicle-type">Vehicle type</label><input id="admin-partner-vehicle-type" name="vehicleType" maxlength="32" required></div>
          <div class="field"><label for="admin-partner-vehicle-number">Vehicle number</label><input id="admin-partner-vehicle-number" name="vehicleNumber" maxlength="24" required></div>
          <p class="admin-form-feedback" data-feedback role="status" hidden></p>
          <button class="button admin-account-submit" type="submit">Create delivery partner account</button>
        </form>
      </section>
    </div>
    <div class="section-head admin-section-heading"><div><h2>Pending Delivery Partners</h2><p class="subtle">Approval does not switch availability on.</p></div><button class="button secondary small" data-action="reload">Refresh list</button></div>
    ${partners.length ? `<div class="admin-card-grid">${partners.map(partner => `<article class="card admin-partner-card"><div class="card-top"><h3>${esc(partner.name)}</h3>${adminStatusBadge(partner.status)}</div><p>${esc(partner.email)} · ${esc(partner.phone)}</p><p>Vehicle: ${esc(partner.vehicleType)} · ${esc(partner.vehicleNumber)}</p><p>Partner ID ${esc(partner.id)} · Availability ${partner.available ? 'On' : 'Off'}</p><div class="actions"><button class="button small" data-action="delivery-partner-status" data-id="${esc(partner.id)}" data-status="APPROVED">Approve</button><button class="button danger small" data-action="delivery-partner-status" data-id="${esc(partner.id)}" data-status="REJECTED">Reject</button></div></article>`).join('')}</div>` : '<div class="empty"><strong>No pending delivery partners</strong>New partner profiles awaiting review will appear here.</div>'}`;
}

root.addEventListener('change', event => {
  if (event.target.id === 'checkout-address' && session.role === 'CUSTOMER') {
    session.addressId = event.target.value;
  }
  if (event.target.id === 'admin-restaurant-directory-status' && session.role === 'ADMIN') {
    session.adminRestaurantStatus = event.target.value;
    session.adminRestaurantPage = 0;
    void loadView();
  }
  if (event.target.id === 'menu-food-image') {
    const form = event.target.form;
    const file = event.target.files?.[0];
    const feedback = form?.querySelector('[data-image-feedback]');
    if (!form || !feedback) return;
    feedback.hidden = true;
    if (!file) return;
    const extension = file.name.split('.').pop()?.toLowerCase();
    const allowed = ['jpg', 'jpeg', 'png', 'webp'].includes(extension)
      && (!file.type || ['image/jpeg', 'image/png', 'image/webp'].includes(file.type.toLowerCase()));
    if (!allowed || file.size > 5 * 1024 * 1024) {
      event.target.value = '';
      if (form._foodImagePreviewUrl) URL.revokeObjectURL(form._foodImagePreviewUrl);
      form._foodImagePreviewUrl = null;
      const preview = form.querySelector('[data-image-preview]');
      const imageUrl = form.querySelector('[name="imageUrl"]')?.value.trim();
      preview.hidden = !imageUrl;
      if (imageUrl) {
        preview.querySelector('[data-image-preview-img]').src = imageUrl;
        preview.querySelector('[data-image-preview-name]').textContent = 'Current image';
      }
      feedback.textContent = file.size > 5 * 1024 * 1024
        ? 'Choose an image that is 5 MB or smaller.'
        : 'Choose a JPG, JPEG, PNG or WEBP image.';
      feedback.hidden = false;
      return;
    }
    if (form._foodImagePreviewUrl) URL.revokeObjectURL(form._foodImagePreviewUrl);
    form._foodImagePreviewUrl = URL.createObjectURL(file);
    const preview = form.querySelector('[data-image-preview]');
    const image = preview.querySelector('[data-image-preview-img]');
    preview.hidden = false;
    image.src = form._foodImagePreviewUrl;
    image.alt = `Preview: ${file.name}`;
    preview.querySelector('[data-image-preview-name]').textContent = file.name;
  }
});

root.addEventListener('submit', async event => {
  if (event.target.id === 'restaurant-self-registration-form') {
    event.preventDefault();
    const form = event.target;
    if (!form.reportValidity() || form.dataset.saving === 'true') return;
    const values = Object.fromEntries(new FormData(form));
    const feedback = form.querySelector('[data-feedback]');
    form.dataset.saving = 'true';
    const submit = form.querySelector('[type="submit"]');
    submit.disabled = true;
    feedback.hidden = true;
    try {
      await request('/api/v1/auth/register/restaurant', {
        method: 'POST',
        body: JSON.stringify({
          ownerName: String(values.ownerName).trim(), email: String(values.email).trim(),
          ownerPhone: String(values.ownerPhone).trim(), password: values.password,
          restaurantName: String(values.restaurantName).trim(), cuisine: String(values.cuisine).trim(),
          restaurantPhone: String(values.restaurantPhone).trim(),
          addressLine: String(values.addressLine).trim(), city: String(values.city).trim()
        })
      });
      renderRestaurantRegistration('Application submitted. Your restaurant is awaiting Admin approval. You can sign in after it is approved.', true);
    } catch (error) {
      feedback.textContent = error.message || 'Unable to submit the application. Check the details and try again.';
      feedback.hidden = false;
    } finally {
      if (form.isConnected) {
        form.dataset.saving = 'false';
        submit.disabled = false;
      }
    }
    return;
  }
  if (event.target.id === 'admin-restaurant-directory-search') {
    event.preventDefault();
    if (session.role !== 'ADMIN') return;
    const values = Object.fromEntries(new FormData(event.target));
    session.adminRestaurantQuery = String(values.q || '').trim();
    session.adminRestaurantStatus = String(values.status || '');
    session.adminRestaurantPage = 0;
    await loadView();
    return;
  }
  if (event.target.id === 'restaurant-location-form') {
    event.preventDefault();
    if (session.role !== 'RESTAURANT') return;
    const form = event.target; if (!form.reportValidity() || form.dataset.saving === 'true') return;
    const values = Object.fromEntries(new FormData(form));
    const feedback = form.querySelector('[data-feedback]');
    form.dataset.saving = 'true'; form.querySelector('[type="submit"]').disabled = true; feedback.hidden = true;
    try {
      await request('/api/v1/restaurants/me/location', { method: 'PUT', body: JSON.stringify({ latitude: Number(values.latitude), longitude: Number(values.longitude) }) });
      notify('Restaurant coordinates saved.'); await loadView();
    } catch (error) { feedback.textContent = error.message || 'Unable to save restaurant coordinates.'; feedback.hidden = false; }
    finally { form.dataset.saving = 'false'; if (form.isConnected) form.querySelector('[type="submit"]').disabled = false; }
    return;
  }
  if (event.target.id === 'address-coordinates-form') {
    event.preventDefault();
    if (session.role !== 'CUSTOMER') return;
    const form = event.target; if (!form.reportValidity() || form.dataset.saving === 'true') return;
    const values = Object.fromEntries(new FormData(form)); const feedback = form.querySelector('[data-feedback]');
    form.dataset.saving = 'true'; form.querySelector('[type="submit"]').disabled = true; feedback.hidden = true;
    try {
      await request(`/api/v1/customers/me/addresses/${encodeURIComponent(form.dataset.addressId)}/coordinates`, { method: 'PUT', body: JSON.stringify({ latitude: Number(values.latitude), longitude: Number(values.longitude) }) });
      notify('Delivery address coordinates saved.'); await loadView();
    } catch (error) { feedback.textContent = error.message || 'Unable to save address coordinates.'; feedback.hidden = false; }
    finally { form.dataset.saving = 'false'; if (form.isConnected) form.querySelector('[type="submit"]').disabled = false; }
    return;
  }
  if (event.target.id === 'dish-search-form') {
    event.preventDefault();
    session.dishSearch = document.querySelector('#dish-search').value.trim();
    session.dishPage = 0;
    await loadView(); return;
  }
  if (event.target.id === 'restaurant-menu-form') {
    event.preventDefault();
    const form = event.target, error = form.querySelector('#menu-form-error');
    if (form.dataset.saving === 'true') return;
    if (!form.reportValidity()) return;
    const values = Object.fromEntries(new FormData(form));
    const payload = { name: values.name.trim(), categoryId: Number(values.categoryId), description: values.description.trim(),
      price: Number(values.price), vegetarian: values.vegetarian === 'true',
      preparationTimeMinutes: Number(values.preparationTimeMinutes), imageUrl: values.imageUrl.trim() };
    if (!payload.name) { error.textContent = 'Enter an item name.'; error.hidden = false; return; }
    const id = form.dataset.id;
    if (!id) payload.stockQuantity = Number(values.stockQuantity);
    form.dataset.saving = 'true'; form.querySelector('[type="submit"]').disabled = true; error.hidden = true;
    try {
      const imageFile = form.querySelector('[name="foodImage"]')?.files?.[0];
      if (imageFile) {
        const multipart = new FormData();
        multipart.append('image', imageFile);
        const uploaded = await request('/api/v1/restaurants/me/menu/images', { method: 'POST', body: multipart });
        payload.imageUrl = uploaded.imageUrl;
      }
      await request(id ? `/api/v1/restaurants/me/menu/${id}` : '/api/v1/restaurants/me/menu', {method: id ? 'PATCH' : 'POST', body: JSON.stringify(payload)});
      if (form._foodImagePreviewUrl) URL.revokeObjectURL(form._foodImagePreviewUrl);
      notify(id ? 'Menu item updated.' : 'Menu item created.'); await loadView();
    } catch (err) { error.textContent = err.message || 'Unable to save menu item.'; error.hidden = false; }
    finally { form.dataset.saving = 'false'; form.querySelector('[type="submit"]').disabled = false; }
    return;
  }
  if (event.target.id === 'discovery-search-form') {
    event.preventDefault();
    session.catalogSearch = document.querySelector('#discovery-search')?.value.trim() || '';
    session.catalogPage = 0;
    await loadView();
    return;
  }
  if (event.target.id === 'discovery-search-form') { event.preventDefault(); return; }
  if (event.target.id === 'address-form') {
    event.preventDefault(); const form = event.target; const error = document.querySelector('#address-error'); error.hidden = true;
    try {
      const values = Object.fromEntries(new FormData(form).entries());
      const latitude = values.latitude.trim(), longitude = values.longitude.trim();
      await request('/api/v1/customers/me/addresses', { method: 'POST', body: JSON.stringify({
        label: values.label, line1: values.line1, line2: values.line2, city: values.city, pincode: values.pincode,
        latitude: latitude ? Number(latitude) : null, longitude: longitude ? Number(longitude) : null
      }) });
      notify('Address saved to your account.'); await loadView();
    } catch (err) { error.textContent = err.message; error.hidden = false; }
    return;
  }
  if (event.target.id === 'checkout-form') {
    event.preventDefault(); const error = document.querySelector('#checkout-error'); error.hidden = true;
    const addressId = Number(document.querySelector('#checkout-address')?.value);
    if (!Number.isSafeInteger(addressId) || addressId <= 0) { error.textContent = 'Select a delivery address.'; error.hidden = false; return; }
    try {
      session.checkoutKey ||= crypto.randomUUID();
      const order = await request('/api/v1/orders/checkout', { method: 'POST', headers: { 'Idempotency-Key': session.checkoutKey }, body: JSON.stringify({ addressId }) });
      session.checkoutKey = null;
      const target = document.querySelector('#view-content');
      target.innerHTML = `<div class="notice warning"><strong>Demo checkout succeeded.</strong> No real money was collected. Final server-calculated total: ${money(order.total)}.</div>${orderCard(order, false)}<button class="button secondary" data-action="view" data-view="orders">View order history</button>`;
    } catch (err) { error.textContent = `${err.message} Your cart remains available; retry safely with the same checkout key.`; error.hidden = false; }
    return;
  }
  if (event.target.id === 'delivery-location-form') {
    event.preventDefault();
    if (session.role !== 'DELIVERY_PARTNER') return;
    const form = event.target;
    if (!form.reportValidity() || form.dataset.saving === 'true') return;
    const feedback = form.querySelector('[data-feedback]');
    const values = Object.fromEntries(new FormData(form).entries());
    form.dataset.saving = 'true';
    form.querySelector('[type="submit"]').disabled = true;
    feedback.hidden = true;
    try {
      await request('/api/v1/delivery-partners/me/presence/location', { method: 'PUT',
        body: JSON.stringify({ latitude: Number(values.latitude), longitude: Number(values.longitude) }) });
      notify('Delivery location updated.');
      await loadView();
    } catch (error) {
      feedback.textContent = error.message || 'Unable to update location.';
      feedback.dataset.state = 'error';
      feedback.hidden = false;
    } finally {
      form.dataset.saving = 'false';
      if (form.isConnected) form.querySelector('[type="submit"]').disabled = false;
    }
    return;
  }
  if (event.target.id === 'admin-food-category-form') {
    event.preventDefault();
    if (session.role !== 'ADMIN') return;
    const form = event.target;
    if (!form.reportValidity() || form.dataset.saving === 'true') return;
    const values = Object.fromEntries(new FormData(form).entries());
    const feedback = form.querySelector('[data-feedback]');
    const submitButton = form.querySelector('[type="submit"]');
    form.dataset.saving = 'true';
    submitButton.disabled = true;
    feedback.hidden = true;
    try {
      await request('/api/v1/admin/food-categories', { method: 'POST',
        body: JSON.stringify({ name: values.name.trim(), displayOrder: Number(values.displayOrder) }) });
      session.adminNotice = 'Food category created.';
      await loadView();
    } catch (error) {
      const fieldErrors = (error.fieldErrors || []).map(item => `${item.field}: ${item.message}`).join(' ');
      feedback.textContent = fieldErrors || error.message || 'Unable to create food category.';
      feedback.dataset.state = 'error';
      feedback.hidden = false;
    } finally {
      form.dataset.saving = 'false';
      if (submitButton.isConnected) submitButton.disabled = false;
    }
    return;
  }
  if (event.target.id === 'admin-restaurant-account-form'
      || event.target.id === 'admin-delivery-partner-account-form') {
    event.preventDefault();
    if (session.role !== 'ADMIN') return;
    const form = event.target;
    if (form.dataset.saving === 'true' || !form.reportValidity()) return;
    const values = Object.fromEntries(new FormData(form).entries());
    const passwordInput = form.elements.namedItem('password');
    const isRestaurant = form.id === 'admin-restaurant-account-form';
    const payload = isRestaurant ? {
      name: values.name.trim(), email: values.email.trim(), phone: values.phone.trim(), password: values.password,
      restaurant: {
        name: values.restaurantName.trim(), description: values.description.trim() || null,
        phone: values.restaurantPhone.trim(), addressLine: values.addressLine.trim(), city: values.city.trim(),
        cuisine: values.cuisine.trim(), locationId: values.locationId ? Number(values.locationId) : null,
        openingTime: values.openingTime || null, closingTime: values.closingTime || null
      }
    } : {
      name: values.name.trim(), email: values.email.trim(), phone: values.phone.trim(), password: values.password,
      vehicleType: values.vehicleType.trim(), vehicleNumber: values.vehicleNumber.trim()
    };
    const feedback = form.querySelector('[data-feedback]');
    const submitButton = form.querySelector('[type="submit"]');
    if (passwordInput) passwordInput.value = '';
    feedback.hidden = true;
    form.dataset.saving = 'true';
    submitButton.disabled = true;
    try {
      const result = await request(isRestaurant ? '/api/v1/admin/accounts/restaurants'
        : '/api/v1/admin/accounts/delivery-partners', { method: 'POST', body: JSON.stringify(payload) });
      form.reset();
      session.adminNotice = `${isRestaurant ? 'Restaurant' : 'Delivery partner'} account created. Profile status: ${result.profileStatus}.`;
      await loadView();
    } catch (error) {
      const fieldErrors = (error.fieldErrors || []).map(item => `${item.field}: ${item.message}`).join(' ');
      feedback.textContent = fieldErrors ? `Please correct these fields: ${fieldErrors}`
        : (error.message || 'The account could not be created.');
      feedback.dataset.state = 'error';
      feedback.hidden = false;
    } finally {
      form.dataset.saving = 'false';
      if (submitButton.isConnected) submitButton.disabled = false;
    }
    return;
  }
  if (event.target.id !== 'auth-form') return;
  event.preventDefault(); const form = event.target; const data = Object.fromEntries(new FormData(form).entries());
  const error = document.querySelector('#form-error'); error.hidden = true;
  try {
    if (form.dataset.register === 'true') {
      await request('/api/v1/auth/register', { method: 'POST', body: JSON.stringify(data) });
      notify('Account created. Sign in to continue.'); renderAuth(false); return;
    }
    const result = await request('/api/v1/auth/login', { method: 'POST', body: JSON.stringify({ email: data.email, password: data.password }) });
    const expectedRole = form.dataset.role || 'CUSTOMER';
    const actualRole = roleName(result.accessToken);
    if (actualRole !== expectedRole) {
      const labels = { CUSTOMER: 'Customer', RESTAURANT: 'Restaurant', DELIVERY_PARTNER: 'Delivery Partner', ADMIN: 'Admin' };
      await clearLoginAfterRoleMismatch();
      const roleMessage = actualRole && labels[actualRole]
        ? `This account is set up for ${labels[actualRole]} sign-in. Choose that sign-in page to continue.`
        : 'This account does not have a supported MEALISTA role. Please contact your administrator.';
      renderAuth(false, expectedRole, roleMessage);
      return;
    }
    setToken(result.accessToken); session.view = 'home'; await showHome();
  } catch (err) { error.textContent = err.message; error.hidden = false; }
});

document.addEventListener('click', async event => {
  if (!event.target.closest?.('.customer-cart-float')) setCustomerCartPreview(false);
  if (event.target.closest('[data-guest-modal-close]')) {
    closeGuestSigninPrompt();
    return;
  }
  const modalActionButton = event.target.closest('[data-guest-modal-action]');
  if (modalActionButton) {
    closeGuestSigninPrompt();
    return renderAuth(modalActionButton.dataset.guestModalAction === 'register');
  }
  const cuisineButton = event.target.closest('[data-cuisine]');
  if (cuisineButton) {
    session.catalogCuisine = cuisineButton.dataset.cuisine === 'all' ? '' : cuisineButton.dataset.cuisine;
    session.catalogPage = 0;
    await loadView();
    return;
  }
  const button = event.target.closest('[data-action]'); if (!button) return;
  const action = button.dataset.action;
  try {
    if (action === 'dish-category') { session.dishCategory = button.dataset.value; session.dishPage = 0; return loadView(); }
    if (action === 'dish-refresh') { dishCatalogLoaded = false; session.dishPage = 0; return loadView(); }
    if (action === 'dish-page') { session.dishPage = Math.max(0, Number(button.dataset.page) || 0); return loadView(); }
    if (action === 'dish-open') {
      dishSelection = dishCatalog.find(d => String(d.item.id) === button.dataset.id && String(d.restaurant.id) === button.dataset.restaurant) || null;
      session.view = 'dish-detail'; window.scrollTo(0, 0); return showHome();
    }
    if (action === 'dish-add') {
      if (!session.token) { openGuestSigninPrompt(); return; }
      if (session.role !== 'CUSTOMER') return;
      const input = document.querySelector('#dish-quantity');
      if (!dishSelection || !input.reportValidity()) return;
      button.disabled = true;
      try {
        await request('/api/v1/cart/items', {method: 'POST', body: JSON.stringify({foodItemId: dishSelection.item.id, quantity: Number(input.value)})});
        notify('Added to your cart.');
        await refreshCustomerFloatingCart();
      } finally { button.disabled = false; }
      return;
    }
    if (action === 'login' || action === 'register') return renderAuth(action === 'register');
    if (action === 'restaurant-register') return renderRestaurantRegistration();
    if (action === 'auth-role') return renderAuth(false, button.dataset.role || 'CUSTOMER');
    if (action === 'auth-toggle') return renderAuth(button.dataset.register !== 'true', button.dataset.role || 'CUSTOMER');
    if (action === 'home') { session.view = 'home'; return showHome(); }
    if (action === 'view') { event.preventDefault(); session.view = button.dataset.view; if (session.view === 'cart') session.checkoutStage = false; return showHome(); }
    if (action === 'checkout-start') {
      if (session.role !== 'CUSTOMER' || session.view !== 'cart') return;
      session.checkoutStage = true;
      return loadView();
    }
    if (action === 'checkout-back') {
      if (session.role !== 'CUSTOMER' || session.view !== 'cart') return;
      session.checkoutStage = false;
      return loadView();
    }
    if (action === 'customer-cart-preview-toggle') {
      const floating = button.closest('.customer-cart-float');
      setCustomerCartPreview(!floating?.classList.contains('is-preview-open'));
      return;
    }
    if (action === 'catalog-page') { session.catalogPage = Math.max(0, Number(button.dataset.page) || 0); return loadView(); }
    if (action === 'order-page') { session.orderPage = Math.max(0, Number(button.dataset.page) || 0); return loadView(); }
    if (action === 'logout') {
      await bootstrapCsrf();
      const response = await fetch('/api/v1/auth/logout', { method: 'POST', credentials: 'include', headers: { 'X-XSRF-TOKEN': session.csrf } });
      if (!response.ok) throw new Error('Sign out could not be completed. Please retry.');
      clearSession(); notify('Signed out.'); return showHome();
    }
    if (action === 'reload') return loadView();
    if (action === 'restaurant-detail' && session.role === 'CUSTOMER') {
      const page = await request(`/api/v1/restaurants?page=${session.catalogPage}&size=12&sortBy=name&sortDirection=ASC${session.catalogSearch ? `&name=${encodeURIComponent(session.catalogSearch)}` : ''}${session.catalogCuisine ? `&cuisine=${encodeURIComponent(session.catalogCuisine)}` : ''}`);
      session.restaurant = page.content?.find(r => String(r.id) === button.dataset.id) || null;
      session.restaurantId = button.dataset.id; session.restaurantName = session.restaurant?.name || null; session.view = 'restaurant-detail'; return showHome();
    }
    if (action === 'menu') { session.restaurantId = button.dataset.id; session.restaurantName = button.dataset.name; session.view = 'menu'; return showHome(); }
    if (action === 'order-detail') { session.selectedOrder = await request(`/api/v1/orders/${button.dataset.id}`); session.view = 'order-detail'; return showHome(); }
    if (action === 'copy-order-reference') {
      try {
        await navigator.clipboard.writeText(button.dataset.value || '');
        notify('Full order ID copied.');
      } catch {
        const reference = button.dataset.value || '';
        window.prompt('Copy the full order ID:', reference);
      }
      return;
    }
    if (action === 'add-cart') {
      if (!session.token) { openGuestSigninPrompt(); return; }
      if (session.role !== 'CUSTOMER') return;
      await request('/api/v1/cart/items', { method: 'POST', body: JSON.stringify({ foodItemId: Number(button.dataset.id), quantity: 1 }) }); notify('Added to your cart.'); await refreshCustomerFloatingCart(); return;
    }
    if (action === 'quantity') { await request(`/api/v1/cart/items/${button.dataset.id}`, { method: 'PATCH', body: JSON.stringify({ quantity: Number(button.dataset.quantity) }) }); return loadView(); }
    if (action === 'remove-cart') { await request(`/api/v1/cart/items/${button.dataset.id}`, { method: 'DELETE' }); notify('Item removed.'); return loadView(); }
    if (action === 'restaurant-status') {
      if (session.role !== 'ADMIN') return;
      await request(`/api/v1/admin/restaurants/${button.dataset.id}/status`, { method: 'PATCH', body: JSON.stringify({ status: button.dataset.status }) });
      notify(`Restaurant status changed to ${button.dataset.status}.`);
      if (button.dataset.returnView === 'admin-restaurant-detail' && session.selectedAdminRestaurant?.id === Number(button.dataset.id)) {
        session.selectedAdminRestaurant.status = button.dataset.status;
        return loadView();
      }
      if (button.dataset.returnView === 'all-restaurants') { session.view = 'all-restaurants'; return loadView(); }
      return loadView();
    }
    if (action === 'admin-restaurant-detail') {
      if (session.role !== 'ADMIN') return;
      session.selectedAdminRestaurant = session.adminRestaurantRows.find(row => String(row.id) === String(button.dataset.id)) || null;
      session.view = 'admin-restaurant-detail';
      return showHome();
    }
    if (action === 'admin-restaurant-page') {
      if (session.role !== 'ADMIN') return;
      session.adminRestaurantPage = Math.max(0, Number(button.dataset.page) || 0);
      return loadView();
    }
    if (action === 'admin-restaurant-clear') {
      if (session.role !== 'ADMIN') return;
      session.adminRestaurantQuery = '';
      session.adminRestaurantStatus = '';
      session.adminRestaurantPage = 0;
      return loadView();
    }
    if (action === 'delivery-partner-status') {
      if (session.role !== 'ADMIN') return;
      const nextStatus = button.dataset.status;
      if (!['APPROVED', 'REJECTED'].includes(nextStatus)) return;
      const label = nextStatus === 'APPROVED' ? 'approve' : 'reject';
      if (!confirm(`Are you sure you want to ${label} this delivery-partner profile?`)) return;
      button.disabled = true;
      try {
        await request(`/api/v1/admin/delivery-partners/${button.dataset.id}/status`, {
          method: 'PATCH', body: JSON.stringify({ status: nextStatus })
        });
        session.adminNotice = `Delivery-partner profile ${nextStatus.toLowerCase()}.`;
        return await loadView();
      } finally { button.disabled = false; }
    }
    if (action === 'restaurant-detail') {
      const detail = await request(`/api/v1/admin/restaurants/${button.dataset.id}`);
      const target = document.querySelector('#view-content');
      target.innerHTML = `<div class="section-head admin-section-heading"><h2>Restaurant application</h2><button class="button secondary small" data-action="view" data-view="pending-restaurants">Back to review</button></div><section class="panel admin-detail-panel"><div class="card-top"><h3>${esc(detail.name)}</h3>${adminStatusBadge(detail.status)}</div><p>${esc(detail.description || '')}</p><p>${esc(detail.cuisine)} · ${esc(detail.city)} · ${esc(detail.addressLine)}</p><p>Contact ${esc(detail.phone || 'not supplied')}</p><p>Hours ${esc(detail.openingTime || '—')}–${esc(detail.closingTime || '—')}</p></section>`;
      return;
    }
    if (action === 'order-state') {
      if (button.dataset.state !== 'reject' && !confirm(`Proceed with ${button.dataset.state} for this order?`)) return;
      let body; if (button.dataset.state === 'reject') { const reason = prompt('Reason for rejecting this order (required, max 255 characters):'); if (!reason?.trim() || reason.trim().length > 255) return notify('Enter a reason of 1–255 characters.', true); body = JSON.stringify({ reason: reason.trim() }); }
      await request(`/api/v1/restaurants/me/orders/${button.dataset.id}/${button.dataset.state}`, { method: 'POST', ...(body ? { body } : {}) }); notify('Order status updated.'); return loadView();
    }
    if (action === 'restaurant-order-detail') { session.restaurantOrderId = button.dataset.id; session.view = 'restaurant-order-detail'; return showHome(); }
    if (action === 'menu-new' || action === 'menu-edit') {
      return openMenuEditor(button.dataset.id);
    }
    if (action === 'menu-cancel') { document.querySelector('#menu-editor').hidden = true; return; }
    if (action === 'menu-image-remove') {
      const form = button.closest('#restaurant-menu-form');
      const input = form?.querySelector('[name="foodImage"]');
      if (!form || !input) return;
      input.value = '';
      if (form._foodImagePreviewUrl) URL.revokeObjectURL(form._foodImagePreviewUrl);
      form._foodImagePreviewUrl = null;
      const preview = form.querySelector('[data-image-preview]');
      const existingUrl = form.querySelector('[name="imageUrl"]')?.value.trim();
      preview.hidden = !existingUrl;
      if (existingUrl) {
        preview.querySelector('[data-image-preview-img]').src = existingUrl;
        preview.querySelector('[data-image-preview-img]').alt = 'Current food image';
        preview.querySelector('[data-image-preview-name]').textContent = 'Current image';
      }
      return;
    }
    if (action === 'menu-delete') { if (!confirm('Delete this menu item? This cannot be undone.')) return; await request(`/api/v1/restaurants/me/menu/${button.dataset.id}`, { method: 'DELETE' }); notify('Menu item deleted.'); return loadView(); }
    if (action === 'menu-availability') { await request(`/api/v1/restaurants/me/menu/${button.dataset.id}/availability`, { method: 'PATCH', body: JSON.stringify({ available: button.dataset.value === 'true' }) }); notify('Availability updated.'); return loadView(); }
    if (action === 'menu-stock') {
      const input = button.parentElement.querySelector('[name="stockQuantity"]');
      if (!input?.value || !input.reportValidity()) return;
      const stockQuantity = Number(input.value);
      if (!Number.isSafeInteger(stockQuantity) || stockQuantity < 0) return notify('Enter a valid stock quantity.', true);
      button.disabled = true;
      try {
        await request(`/api/v1/restaurants/me/menu/${button.dataset.id}/stock`, { method: 'PATCH', body: JSON.stringify({ stockQuantity }) });
        notify('Stock updated.'); return await loadView();
      } finally { button.disabled = false; }
    }
    if (action === 'restaurant-offer') { const partnerId = Number(document.querySelector(`[data-partner-for="${button.dataset.id}"]`)?.value); if (!Number.isInteger(partnerId) || partnerId <= 0) return notify('Enter a positive delivery partner ID.', true); const result = await request(`/api/v1/restaurants/me/orders/${button.dataset.id}/delivery-offers`, { method: 'POST', body: JSON.stringify({ deliveryPartnerId: partnerId }) }); notify(`Offer ${result.assignmentId} created · ${result.status} · attempt ${result.attemptNo}. This does not mean it was accepted.`); return loadView(); }
    if (action === 'offer') {
      const partnerId = prompt('Enter the delivery partner ID to offer this order to:'); if (!partnerId || !/^\d+$/.test(partnerId)) return;
      await request(`/api/v1/restaurants/me/orders/${button.dataset.id}/delivery-offers`, { method: 'POST', body: JSON.stringify({ deliveryPartnerId: Number(partnerId) }) }); notify('Delivery offer created.'); return loadView();
    }
    if (action === 'offer-decision') {
      const accept = button.dataset.kind === 'accept';
      let body;
      if (!accept) { const reason = prompt('Reason for declining this delivery offer:'); if (!reason?.trim()) return; body = JSON.stringify({ reason: reason.trim() }); }
      await request(`/api/v1/delivery-partners/me/offers/${button.dataset.id}/${accept ? 'accept' : 'decline'}`, { method: 'POST', ...(body ? { body } : {}) }); notify(accept ? 'Offer accepted.' : 'Offer declined.'); return loadView();
    }
    if (action === 'claim') { await request(`/api/v1/delivery-partners/me/open-orders/${button.dataset.id}/claim`, { method: 'POST' }); notify('Open order claimed.'); session.view = 'offers'; return showHome(); }
    if (action === 'delivery-availability') {
      if (session.role !== 'DELIVERY_PARTNER') return;
      await request('/api/v1/delivery-partners/me/presence/availability', {
        method: 'PATCH', body: JSON.stringify({ available: button.dataset.value === 'true' })
      });
      notify(button.dataset.value === 'true' ? 'You are online for delivery offers.' : 'You are offline.');
      return loadView();
    }
    if (action === 'simulation') {
      if (session.role !== 'DELIVERY_PARTNER') return;
      const command = button.dataset.command;
      const id = button.dataset.id;
      const result = await request(`/api/v1/delivery-partners/me/assignments/${encodeURIComponent(id)}/simulation/${command}`, { method: 'POST' });
      if (command === 'stop') deliverySimulationStates.delete(String(id));
      else deliverySimulationStates.set(String(id), result);
      const panel = button.closest('[data-simulation-panel]');
      if (panel) {
        panel.outerHTML = deliverySimulationControls({ assignmentId: id, status: 'ACCEPTED' });
      }
      return;
    }
    if (action === 'delivery-state') { await request(`/api/v1/delivery-partners/me/assignments/${button.dataset.id}/${button.dataset.state}`, { method: 'POST' }); notify('Delivery status updated.'); return loadView(); }
    if (action === 'delivery-fail') {
      const reason = prompt('Briefly describe why delivery cannot be completed:'); if (!reason?.trim()) return;
      const classification = prompt('Classification: RECIPIENT_NOT_REACHED, LOCATION_ACCESS_ISSUE, PACKAGE_CONDITION_ISSUE, ORDER_CONTENT_ISSUE, DELIVERY_INTERRUPTED, SAFETY_OR_EMERGENCY, OTHER', 'OTHER');
      if (!classification) return;
      const method = prompt('Enter an actual contact method: PHONE_CALL, SMS, IN_APP_MESSAGE, OTHER'); if (!method) return;
      const outcome = prompt('Enter the actual contact outcome: ANSWERED, NO_ANSWER, BUSY, MESSAGE_SENT, FAILED, OTHER'); if (!outcome) return;
      const note = prompt('Optional factual note about that contact attempt:') || '';
      await request(`/api/v1/delivery-partners/me/assignments/${button.dataset.id}/fail`, { method: 'POST', body: JSON.stringify({ reason: reason.trim(), classification, contactAttempts: [{ method, outcome, note }] }) });
      notify('Delivery failure recorded.'); return loadView();
    }
  } catch (error) { notify(error.message || 'The action could not be completed.', true); }
});

root.addEventListener('pointerover', event => {
  if (!window.matchMedia('(hover: hover) and (pointer: fine)').matches) return;
  const floating = event.target.closest('.customer-cart-float');
  if (floating && !floating.contains(event.relatedTarget)) setCustomerCartPreview(true);
});
root.addEventListener('pointerout', event => {
  if (!window.matchMedia('(hover: hover) and (pointer: fine)').matches) return;
  const floating = event.target.closest('.customer-cart-float');
  if (floating && !floating.contains(event.relatedTarget)) setCustomerCartPreview(false);
});
root.addEventListener('focusin', event => {
  if (event.target.closest('.customer-cart-float')) setCustomerCartPreview(true);
});
root.addEventListener('focusout', event => {
  const floating = event.target.closest('.customer-cart-float');
  if (floating && !floating.contains(event.relatedTarget)) setCustomerCartPreview(false);
});

await bootstrapCsrf().catch(() => {});
if (session.csrf) await refreshSession(true).catch(() => {});
(session.token ? showHome() : showGuestDiscovery()).catch(pageError);
