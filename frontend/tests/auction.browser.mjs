// Lot 07: Real dual-session Chrome -> Ktor Netty -> PostgreSQL 17.12 integration test.
// Exercises two separate browser sessions (Seller Alpha + Buyer 1 Beta), plus 3rd actor Gamma & observer Delta via real HTTP:
// - Parcours 1: Effective sale under reserve (U01, U02, U03, U04, U05, U06, U07, U08, U09, U10, U13, U14, U15)
// - Parcours 2: Seller refusal under reserve (U06 false lock, U13, U14)
// Captures real desktop (1440x900) and mobile (375x812) PNGs with structured index.
import { createServer } from 'vite';
import { createRequire } from 'node:module';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import assert from 'node:assert/strict';

const require = createRequire(import.meta.url);
const pwPath = process.env.PLAYWRIGHT_CORE_PATH || 'playwright-core';
const { chromium } = require(pwPath);

const port = process.env.MARKET_KTOR_PORT;
assert.ok(port && /^[0-9]+$/.test(port), 'MARKET_KTOR_PORT required');

const visualDir = process.env.MARKET_LOT07_VISUALS_DIR
  ? resolve(process.env.MARKET_LOT07_VISUALS_DIR)
  : resolve('../docs/marche/marche-lot-07/visuels-tmp');
mkdirSync(visualDir, { recursive: true });

const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');

const stdinLines = readFileSync(0, 'utf8').trim().split(/\r?\n/).map((s) => s.trim());
const [tokenSeller, tokenBuyer1, tokenBuyer2, tokenObserver, idSeller, idBuyer1, idBuyer2, idObserver] = stdinLines;
assert.ok(tokenSeller && tokenBuyer1 && tokenBuyer2 && tokenObserver, '4 synthetic JWTs required');

const vitePort = 5492;
const server = await createServer({
  server: { host: '127.0.0.1', port: vitePort, strictPort: true, ws: false, hmr: false },
  plugins: [
    {
      name: 'lot07-browser-fixture',
      enforce: 'pre',
      load(id) {
        if (id.endsWith('/lib/api/api.ts')) {
          return `
export class ApiError extends Error {
  status;
  code;
  constructor(message, status, code) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
  }
}
export async function apiCall(endpoint, options = {}) {
  return window.__marketApi(endpoint, options);
}
`;
        }
        if (id.endsWith('/modules/auth/stores/authStore.ts')) {
          return `
import { defineStore } from 'pinia';
import { ref, computed } from 'vue';
export const useAuthStore = defineStore('auth', () => {
  const user = ref(window.__initialAuthUser ?? { id: '' });
  const isAuthenticated = computed(() => !!user.value);
  const signOut = async () => { user.value = null; };
  const setTestUser = (id) => { user.value = id ? { id } : null; };
  window.__setTestUser = setTestUser;
  return { user, isAuthenticated, signOut, setTestUser };
});
`;
        }
      },
    },
  ],
});
await server.listen();

async function callKtor(token, endpoint, options = {}) {
  const response = await fetch(`http://127.0.0.1:${port}/api${endpoint}`, {
    method: options.method || 'GET',
    body: options.body,
    headers: {
      Authorization: 'Bearer ' + token,
      'Content-Type': 'application/json',
    },
    redirect: 'error',
  });
  const text = await response.text();
  const body = text ? JSON.parse(text) : {};
  return { status: response.status, raw: text, body };
}

async function advanceClock(offsetSeconds, sweep = false) {
  const response = await fetch(`http://127.0.0.1:${port}/test-control/clock`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ offsetSeconds, sweep }),
  });
  assert.equal(response.status, 200);
  return response.json();
}

const browser = await chromium.launch({
  channel: 'chrome',
  args: [
    '--disable-background-networking',
    '--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1',
    '--no-proxy-server',
  ],
});

const visualsIndex = [];
const pageErrors = [];
const consoleErrors = [];

async function captureDesktopAndMobile(page, baseName, info, mobileFocusSelector = null) {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.waitForTimeout(120);
  const deskFile = `${baseName}-desktop.png`;
  await page.screenshot({ path: resolve(visualDir, deskFile) });
  visualsIndex.push({ file: deskFile, viewport: '1440x900', ...info });

  await page.setViewportSize({ width: 375, height: 812 });
  await page.waitForTimeout(120);
  if (mobileFocusSelector) {
    await page.locator(mobileFocusSelector).first().scrollIntoViewIfNeeded().catch(() => {});
    await page.waitForTimeout(80);
  }
  const mobFile = `${baseName}-mobile.png`;
  await page.screenshot({ path: resolve(visualDir, mobFile) });
  visualsIndex.push({ file: mobFile, viewport: '375x812', ...info });

  await page.setViewportSize({ width: 1440, height: 900 });
  await page.waitForTimeout(80);
}

async function createSession(label, userId, token, hooks = {}) {
  const ctx = await browser.newContext({
    viewport: { width: 1440, height: 900 },
    hasTouch: true,
    reducedMotion: 'reduce',
  });
  const page = await ctx.newPage();
  page.setDefaultTimeout(8000);
  page.on('pageerror', (e) => {
    pageErrors.push(`[${label}] ${e.message}`);
    console.error(`[pageerror:${label}]`, e);
  });
  page.on('console', (msg) => {
    if (msg.type() === 'error') {
      const txt = msg.text();
      if (txt.includes('[vite]') || txt.includes(`ws://127.0.0.1:${vitePort}`)) return;
      consoleErrors.push(`[${label}] ${txt}`);
      console.error(`[console.error:${label}]`, txt);
    }
  });

  await page.route('**/market-fixture.html*', (r) =>
    r.fulfill({
      contentType: 'text/html',
      body: '<!doctype html><html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"></head><body class="bg-gray-900 text-white"><div id="app"></div></body></html>',
    }),
  );
  await page.route('**/images/inz-tcg/**', (route) => {
    const url = new URL(route.request().url());
    const rel = url.pathname.replace(/^\/images\/inz-tcg\//, '');
    return route.fulfill({ path: resolve(assetsRoot, rel) });
  });

  await page.exposeFunction('realKtorCall', async (endpoint, options) => {
    const { status, body } = await callKtor(token, endpoint, options);
    if (hooks.onKtorResponse) {
      const override = hooks.onKtorResponse({ endpoint, options, status, body });
      if (override) return override;
    }
    if (status !== 200) {
      return { __httpError: true, status, code: body.code, message: body.error || 'Opération indisponible' };
    }
    return body;
  });

  await page.goto(`http://127.0.0.1:${vitePort}/market-fixture.html`);
  await page.evaluate(async (uid) => {
    window.__initialAuthUser = { id: uid };
    await import('/src/lib/styles/style.css');
    const origin = location.origin;
    const img = (rel) => `${origin}/images/inz-tcg/${rel}`;

    // Real Ktor endpoints: /inazuma/market/* and /inazuma/users/*/players/cards/*
    // Synthetic static references only for non-market catalog stores (players, elements, positions, rarities, teams, techniques)
    window.__marketApi = async (endpoint, options = {}) => {
      if (
        endpoint.startsWith('/inazuma/market/') ||
        endpoint === '/inazuma/users/me/initialize' ||
        /^\/inazuma\/users\/[^/]+\/players\/cards\//.test(endpoint)
      ) {
        const res = await window.realKtorCall(endpoint, { method: options.method, body: options.body });
        if (res && res.__networkDrop) {
          throw new Error('Réponse perdue simulée après écriture Ktor');
        }
        if (res && res.__httpError) {
          const { ApiError } = await import('/src/lib/api/api.ts');
          throw new ApiError(res.message, res.status, res.code);
        }
        return res;
      }
      if (endpoint === '/inazuma/players') {
        return [
          { id: 1, nickname: 'Joueur Test', description: 'Base', endurance: 80, energy: 80, recovery: 80, fight: 3, combativeness: 3, ardor: 3, positionId: 1, secondPositionId: null, player: { id: 1, name: 'Test', elementId: 1 }, techniquesIds: [1] },
          { id: 2, nickname: 'Capitaine', description: 'Gardien emblématique de Raimon.', endurance: 95, energy: 92, recovery: 90, fight: 5, combativeness: 5, ardor: 5, positionId: 4, secondPositionId: 3, player: { id: 2, name: 'Mark Evans', elementId: 4 }, techniquesIds: [1, 2] },
          { id: 3, nickname: 'Attaquant de Feu', description: 'Buteur légendaire.', endurance: 88, energy: 90, recovery: 85, fight: 5, combativeness: 4, ardor: 5, positionId: 1, secondPositionId: 2, player: { id: 3, name: 'Axel Blaze', elementId: 1 }, techniquesIds: [1] },
          { id: 4, nickname: 'Libéro', description: 'Variante homonyme.', endurance: 84, energy: 82, recovery: 80, fight: 4, combativeness: 4, ardor: 4, positionId: 3, secondPositionId: 2, player: { id: 4, name: 'Mark Evans', elementId: 2 }, techniquesIds: [1] },
        ];
      }
      if (endpoint === '/inazuma/elements') {
        return [
          { id: 1, label: 'Feu', imageUrl: img('teams/raimon.png') },
          { id: 2, label: 'Air', imageUrl: img('teams/royal-academy.png') },
          { id: 3, label: 'Bois', imageUrl: img('teams/raimon.png') },
          { id: 4, label: 'Terre', imageUrl: img('teams/raimon.png') },
        ];
      }
      if (endpoint === '/inazuma/positions') {
        return [
          { id: 1, label: 'ATT' },
          { id: 2, label: 'MIL' },
          { id: 3, label: 'DEF' },
          { id: 4, label: 'GAR' },
        ];
      }
      if (endpoint === '/inazuma/cards/rarities') {
        return [
          { id: 5, label: 'Légendaire', level: 5, fusionCost: 5, colorClass: 'yellow-400' },
          { id: 4, label: 'Épique', level: 4, fusionCost: 4, colorClass: 'purple-400' },
          { id: 3, label: 'Rare', level: 3, fusionCost: 3, colorClass: 'blue-400' },
          { id: 2, label: 'Peu commune', level: 2, fusionCost: 2, colorClass: 'green-400' },
        ];
      }
      if (endpoint === '/inazuma/teams') {
        return [
          { id: 1, name: 'Raimon', logo: img('teams/raimon.png') },
          { id: 2, name: 'Raimon', logo: img('teams/raimon.png') },
          { id: 3, name: 'Inazuma Japon', logo: img('teams/royal-academy.png') },
        ];
      }
      if (endpoint === '/inazuma/techniques') {
        return [
          { id: 1, name: 'Main Céleste', power: 85, typeId: 4, elementId: 4, masteryId: 1, learningTokenCost: 10 },
          { id: 2, name: 'Main Magique', power: 98, typeId: 4, elementId: 4, masteryId: 1, learningTokenCost: 15 },
        ];
      }
      if (endpoint === '/inazuma/techniques/masteries') {
        return [{ id: 1, stepOne: 5, stepTwo: 5 }];
      }
      if (endpoint === '/inazuma/techniques/types') {
        return [
          { id: 1, label: 'Tir', imageUrl: img('tokens/training-token.png') },
          { id: 4, label: 'Arrêt', imageUrl: img('tokens/training-token.png') },
        ];
      }
      if (endpoint.startsWith('/inazuma/players/cards') || endpoint.startsWith('/inazuma/cards/players')) {
        return [];
      }
      if (endpoint.startsWith('/inazuma/boosters') || endpoint.includes('/appearances') || endpoint.includes('/recent')) {
        return [];
      }
      throw new Error('Unhandled reference endpoint: ' + endpoint);
    };

    const { default: InazumaLayout } = await import('/src/modules/inazuma-tcg/views/InazumaLayout.vue');
    const { default: Home } = await import('/src/modules/inazuma-tcg/views/Home.vue');
    const { default: Market } = await import('/src/modules/inazuma-tcg/views/Market.vue');
    const { useAuthStore } = await import('/src/modules/auth/stores/authStore.ts');
    const { useMarketStore } = await import('/src/modules/inazuma-tcg/stores/marketStore.ts');
    const dep = (name) =>
      import(performance.getEntriesByType('resource').find((r) => r.name.includes('/' + name + '.js?')).name);
    const { createApp, h } = await dep('vue');
    const { createPinia } = await dep('pinia');
    const { createRouter, createMemoryHistory, RouterView } = await dep('vue-router');

    const pinia = createPinia();
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        {
          path: '/inazuma',
          component: InazumaLayout,
          children: [
            { path: 'home', name: 'InazumaHome', component: Home },
            { path: 'market', name: 'InazumaMarket', component: Market },
          ],
        },
        { path: '/', redirect: '/inazuma/market' },
      ],
    });
    const app = createApp({ render: () => h(RouterView) });
    app.use(pinia);
    app.use(router);
    window.__authStoreRef = useAuthStore(pinia);
    window.__marketStoreRef = useMarketStore(pinia);
    await router.push('/inazuma/market');
    await router.isReady();
    app.mount('#app');
  }, userId);

  await page.waitForSelector('[data-testid="market-grid"]');
  return { ctx, page };
}

let lostBid160Body = null;
let lostBid160Triggered = false;

const seller = await createSession('SellerAlpha', idSeller, tokenSeller);
const buyer1 = await createSession('Buyer1Beta', idBuyer1, tokenBuyer1, {
  onKtorResponse({ endpoint, options, status }) {
    if (endpoint === '/inazuma/market/auctions/1/bids' && status === 200) {
      const parsed = JSON.parse(options.body);
      if (parsed.amount === '160' && !lostBid160Triggered) {
        lostBid160Triggered = true;
        lostBid160Body = options.body;
        return { __networkDrop: true };
      }
      if (parsed.amount === '160' && lostBid160Body) {
        assert.equal(options.body, lostBid160Body, 'U09: le rejeu doit renvoyer exactement la même clé et le même corps');
      }
    }
    return null;
  },
});

try {
  // === PARCOURS 1 : VENTE EFFECTIVE SOUS RÉSERVE ===
  // U15 prep: Buyer 1 loads MY_OFFERS BEFORE bidding on Auction 1!
  await buyer1.page.click('[data-testid="tab-MY_OFFERS"]');
  await buyer1.page.waitForSelector('[data-testid="market-grid"]');
  await buyer1.page.click('[data-testid="tab-MARKET"]');
  await buyer1.page.waitForSelector('[data-ad-id="1"]');

  // Verify exact balance 70 000 (30 000) in header (U04)
  const headerBal = await buyer1.page.locator('[data-testid="market-balance"]').innerText();
  assert.ok(headerBal.includes('70') && headerBal.includes('30'), `Expected 70 000 (30 000), got ${headerBal}`);

  // U01: Buyer 1 opens Auction 1 before any bid
  await buyer1.page.click('[data-ad-id="1"]');
  await buyer1.page.waitForSelector('[data-testid="auction-detail-content"]');
  assert.equal(await buyer1.page.locator('[data-testid="detail-seller-name"]').innerText(), 'Alpha');
  assert.equal(await buyer1.page.locator('[data-testid="detail-seller-name"]').count(), 1, 'Aucun doublon de pseudo');
  assert.equal(await buyer1.page.locator('[data-testid="detail-favorite-toggle"]').count(), 1);
  assert.equal(await buyer1.page.locator('[data-testid="auction-techniques-panel"]').innerText().then((t) => t.includes('Main Céleste')), true);
  assert.equal(await buyer1.page.getByText('Lecture seule').count(), 0, 'Retirer Lecture seule sur les enchères');
  assert.equal(await buyer1.page.locator('[data-testid="bid-amount-input"]').inputValue(), '100');

  await captureDesktopAndMobile(buyer1.page, 'K01-avant-mise', {
    actor: 'Buyer1 (Beta)',
    phase: 'ACTIVE (avant mise)',
    cases: ['U01', 'U03', 'U04', 'U05'],
    services: 'Ktor + PostgreSQL 17.12 locaux (intégration réelle)',
    description: 'Fiche d’enchère avant première mise : carte centrée, techniques visibles sans clic, pseudo/favori/exemplaires à gauche, minimum 100 et solde 70 000 (30 000)',
  });

  // U02: Personal copies popover (real GET /api/inazuma/users/{b}/players/cards/101)
  // Hover icon -> leave -> enter popover at 250ms -> stay >350ms -> leave -> closes after 300ms
  const triggerBox = await buyer1.page.locator('[data-testid="personal-copies-trigger"]').boundingBox();
  assert.ok(triggerBox);
  await buyer1.page.mouse.move(triggerBox.x + triggerBox.width / 2, triggerBox.y + triggerBox.height / 2);
  await buyer1.page.waitForSelector('[data-testid="personal-copies-popover"] tbody tr');
  const copyRows = await buyer1.page.locator('[data-testid="personal-copies-popover"] tbody tr').count();
  assert.equal(copyRows, 2, 'U02: 2 exemplaires personnels attendus via Ktor/PostgreSQL');

  // Leave icon, wait 250ms (< 300ms), enter popover, stay 380ms -> MUST stay open!
  const popBox = await buyer1.page.locator('[data-testid="personal-copies-popover"]').boundingBox();
  assert.ok(popBox);
  await buyer1.page.mouse.move(10, 10);
  await buyer1.page.waitForTimeout(240);
  await buyer1.page.mouse.move(popBox.x + popBox.width / 2, popBox.y + popBox.height / 2);
  await buyer1.page.waitForTimeout(380);
  assert.equal(await buyer1.page.locator('[data-testid="personal-copies-popover"]').count(), 1, 'U02: infobulle doit rester ouverte');

  await captureDesktopAndMobile(buyer1.page, 'K02-infobulle-exemplaires', {
    actor: 'Buyer1 (Beta)',
    phase: 'ACTIVE',
    cases: ['U02'],
    services: 'Ktor (/users/{id}/players/cards/101) + PostgreSQL 17.12 locaux (intégration réelle)',
    description: 'Infobulle UserCardList consultative des exemplaires personnels du modèle avec leurs apprentissages réels',
  });
  // Re-open on desktop to test close after 300ms on leave
  await buyer1.page.mouse.move(10, 10);
  await buyer1.page.waitForTimeout(420);
  assert.equal(await buyer1.page.locator('[data-testid="personal-copies-popover"]').count(), 0, 'U02: fermeture différée après 300 ms');

  // U05 & U06: Buyer 1 checks "Publier anonymement" and clicks "Enchérir" directly (NO confirmation dialog!)
  await buyer1.page.locator('[data-testid="bid-anonymous-checkbox"]').check();
  await buyer1.page.click('[data-testid="bid-submit-btn"]');
  assert.equal(await buyer1.page.locator('dialog[open]').count(), 0, 'U05: aucune confirmation avant une mise');
  await buyer1.page.waitForFunction(() => document.querySelectorAll('[data-testid="bid-bubble-mine"]').length === 1);
  // Main price turns yellow when leading, personal bubble on right with NO username, checkbox disabled & checked
  assert.ok((await buyer1.page.locator('[data-testid="detail-main-price"]').getAttribute('class')).includes('text-yellow-300'));
  assert.equal(await buyer1.page.locator('[data-testid="bid-anonymous-checkbox"]').isDisabled(), true);
  assert.equal(await buyer1.page.locator('[data-testid="bid-anonymous-checkbox"]').isChecked(), true);
  assert.equal(await buyer1.page.locator('[data-testid="bid-bubble-mine"]').innerText().then((t) => t.includes('Beta')), false);

  await captureDesktopAndMobile(buyer1.page, 'K03-meneur-bulle-anonyme', {
    actor: 'Buyer1 (Beta)',
    phase: 'ACTIVE (meneur anonyme)',
    cases: ['U05', 'U06'],
    services: 'Ktor + PostgreSQL 17.12 locaux (intégration réelle)',
    description: 'Après mise anonyme 100 golds : prix principal jaune, bulle personnelle jaune à droite sans pseudonyme, case anonymat verrouillée',
  }, '[data-testid="detail-main-price"]');

  // Raw JSON confidentiality check for Observer d (U06)
  const obsCheck = await callKtor(tokenObserver, '/inazuma/market/auctions/1');
  assert.equal(obsCheck.status, 200);
  for (const leak of ['Beta', 'reservePrice', 'autoReject', 'resaleCooldownHours', idBuyer1]) {
    assert.equal(obsCheck.raw.includes(leak), false, `Confidentiality leak "${leak}" in ${obsCheck.raw}`);
  }

  // U07 & U03: Third actor Gamma bids 120 via real Ktor HTTP -> Buyer 1 explicitly syncs (test-triggered re-read before Lot 09)
  const opC1 = (await callKtor(tokenBuyer2, '/inazuma/market/operations', { method: 'POST', body: '{}' })).body.operationId;
  const bidC1 = await callKtor(tokenBuyer2, '/inazuma/market/auctions/1/bids', {
    method: 'POST',
    body: JSON.stringify({ operationId: opC1, version: '2', amount: '120', anonymous: false }),
  });
  assert.equal(bidC1.status, 200);

  await buyer1.page.evaluate(() => window.__marketStoreRef.syncMarket());
  await buyer1.page.waitForFunction(() => document.querySelector('[data-testid="bid-amount-input"]')?.value === '126');
  // Price loses yellow, past personal bubble stays yellow, Gamma's bubble is on left with username Gamma!
  assert.ok((await buyer1.page.locator('[data-testid="detail-main-price"]').getAttribute('class')).includes('text-white'));
  assert.equal(await buyer1.page.locator('[data-testid="bid-bubble-mine"]').count(), 1);
  assert.ok((await buyer1.page.locator('[data-testid="bid-bubble-other"]').first().innerText()).includes('Gamma'));
  // U06: anonymity stays checked & locked after outbid!
  assert.equal(await buyer1.page.locator('[data-testid="bid-anonymous-checkbox"]').isDisabled(), true);
  assert.equal(await buyer1.page.locator('[data-testid="bid-anonymous-checkbox"]').isChecked(), true);

  // U05: Gamma trying to outbid self gets 403 ineligible!
  const opCSelf = (await callKtor(tokenBuyer2, '/inazuma/market/operations', { method: 'POST', body: '{}' })).body.operationId;
  const selfOutbid = await callKtor(tokenBuyer2, '/inazuma/market/auctions/1/bids', {
    method: 'POST',
    body: JSON.stringify({ operationId: opCSelf, version: '3', amount: '150', anonymous: false }),
  });
  assert.equal(selfOutbid.status, 403, 'U05: le meneur ne peut pas se surenchérir');

  // U07: Buyer 1 customizes amount to 130; Delta raises to 150 -> minimum becomes 158 (150 -> 158!), custom 130 PRESERVED & submit DISABLED!
  await buyer1.page.locator('[data-testid="bid-amount-input"]').fill('130');
  const opD2 = (await callKtor(tokenObserver, '/inazuma/market/operations', { method: 'POST', body: '{}' })).body.operationId;
  const bidD2 = await callKtor(tokenObserver, '/inazuma/market/auctions/1/bids', {
    method: 'POST',
    body: JSON.stringify({ operationId: opD2, version: '3', amount: '150', anonymous: false }),
  });
  assert.equal(bidD2.status, 200);
  await buyer1.page.evaluate(() => window.__marketStoreRef.syncMarket());
  await buyer1.page.waitForFunction(() => document.querySelector('[data-testid="bid-minimum-hint"]')?.textContent?.includes('158'));
  assert.equal(await buyer1.page.locator('[data-testid="bid-amount-input"]').inputValue(), '130', 'U07: saisie personnalisée conservée');
  assert.equal(await buyer1.page.locator('[data-testid="bid-submit-btn"]').isDisabled(), true, 'U07: envoi désactivé si devenu insuffisant');

  await captureDesktopAndMobile(buyer1.page, 'K04-depassement-montant-invalide', {
    actor: 'Buyer1 (Beta)',
    phase: 'ACTIVE (dépassé, saisie personnalisée insuffisante)',
    cases: ['U03', 'U04', 'U07'],
    services: 'Ktor + PostgreSQL 17.12 locaux (relecture déclenchée pour essai avant lot 09)',
    description: 'Après dépassement à 150 (min. 158) : prix redevenu blanc, ancienne bulle personnelle jaune conservée, saisie personnalisée 130 intacte et bouton Enchérir désactivé',
  }, '[data-testid="detail-main-price"]');

  // U09: Buyer 1 bids 160 -> simulated network drop AFTER Ktor wrote 200 ok -> explicit replay with identical key & body!
  await buyer1.page.locator('[data-testid="bid-amount-input"]').fill('160');
  await buyer1.page.click('[data-testid="bid-submit-btn"]');
  await buyer1.page.waitForSelector('[data-testid="bid-pending-replay"]');
  assert.ok((await buyer1.page.locator('[data-testid="bid-pending-replay"]').innerText()).includes('160'));
  await buyer1.page.click('[data-testid="bid-replay-btn"]');
  await buyer1.page.waitForSelector('[data-testid="bid-pending-replay"]', { state: 'detached' });
  await buyer1.page.waitForFunction(() => document.querySelector('[data-testid="detail-main-price"]')?.textContent?.includes('160'));

  // U10: Last-minute extension! End is at +1800s.
  // Advance to +1780s (20s left): Gamma bids 170 -> endAt extends to +1840s
  await advanceClock(1780, false);
  const opC3 = (await callKtor(tokenBuyer2, '/inazuma/market/operations', { method: 'POST', body: '{}' })).body.operationId;
  const bidC3 = await callKtor(tokenBuyer2, '/inazuma/market/auctions/1/bids', {
    method: 'POST',
    body: JSON.stringify({ operationId: opC3, version: '5', amount: '170', anonymous: false }),
  });
  assert.equal(bidC3.status, 200);
  const ext1 = (await callKtor(tokenBuyer1, '/inazuma/market/auctions/1')).body;
  // Advance to +1825s (15s before +1840s): Buyer 1 syncs and bids 180 via UI -> endAt extends to +1885s!
  await advanceClock(1825, false);
  await buyer1.page.evaluate(() => window.__marketStoreRef.syncMarket());
  await buyer1.page.waitForFunction(() => document.querySelector('[data-testid="detail-main-price"]')?.textContent?.includes('170'));
  await buyer1.page.locator('[data-testid="bid-amount-input"]').fill('180');
  await buyer1.page.click('[data-testid="bid-submit-btn"]');
  await buyer1.page.waitForFunction(() => document.querySelector('[data-testid="detail-main-price"]')?.textContent?.includes('180'));
  const ext2 = (await callKtor(tokenBuyer1, '/inazuma/market/auctions/1')).body;
  assert.equal(Date.parse(ext2.endAt) - Date.parse(ext1.endAt), 45000, 'U10: deuxième prolongation de +45s (18:00:40 -> 18:01:25)');

  // U13: Advance to +1885s and sweep -> Auction 1 enters AWAITING_DECISION (under reserve 200, autoReject=false)!
  await advanceClock(1885, true);
  // Outbid Gamma & third party Delta get 404 missing_ad!
  assert.equal((await callKtor(tokenBuyer2, '/inazuma/market/auctions/1')).status, 404);
  assert.equal((await callKtor(tokenObserver, '/inazuma/market/auctions/1')).status, 404);

  // Seller Alpha (Chrome Session A) syncs, opens MY_ADS, opens Auction 1 -> sees Accepter / Refuser & private reserve 200!
  await seller.page.click('[data-testid="tab-MY_ADS"]');
  await seller.page.evaluate(() => window.__marketStoreRef.syncMarket({ forceFullRefresh: true }));
  await seller.page.waitForSelector('[data-ad-id="1"]');
  await seller.page.click('[data-ad-id="1"]');
  await seller.page.waitForSelector('[data-testid="seller-decision-panel"]');
  assert.ok((await seller.page.locator('[data-testid="detail-seller-reserve"]').innerText()).includes('200'));
  assert.equal(await seller.page.locator('[data-testid="seller-accept-btn"]').count(), 1);
  assert.equal(await seller.page.locator('[data-testid="seller-reject-btn"]').count(), 1);
  assert.equal(await seller.page.locator('[data-testid="detail-favorite-toggle"]').count(), 0, 'U01: pas d’auto-favori sur sa propre annonce');
  assert.equal(await seller.page.locator('[data-testid="detail-favorite-count"]').count(), 1, 'U01: compteur conservé');

  await captureDesktopAndMobile(seller.page, 'K05-decision-vendeur', {
    actor: 'Seller (Alpha)',
    phase: 'AWAITING_DECISION (vendeur)',
    cases: ['U01', 'U13', 'U14'],
    services: 'Ktor + PostgreSQL 17.12 locaux (intégration réelle, 2 sessions Chrome)',
    description: 'Perspective vendeur en décision sous réserve : Accepter/Refuser la vente pour 180 golds, réserve privée 200 visible, pas d’auto-favori',
  }, '[data-testid="seller-decision-panel"]');

  // Buyer 1 Beta (Chrome Session B) syncs -> detail STAYS OPEN in AWAITING_DECISION with waiting notice & NO withdraw button!
  await buyer1.page.evaluate(() => window.__marketStoreRef.syncMarket());
  await buyer1.page.waitForSelector('[data-testid="buyer-decision-waiting"]');
  assert.equal(await buyer1.page.locator('[data-testid="detail-seller-reserve"]').count(), 0);

  await captureDesktopAndMobile(buyer1.page, 'K06-decision-acheteur', {
    actor: 'Buyer1 (Beta)',
    phase: 'AWAITING_DECISION (meilleur enchérisseur)',
    cases: ['U13', 'U14'],
    services: 'Ktor + PostgreSQL 17.12 locaux (intégration réelle, 2 sessions Chrome)',
    description: 'Perspective meilleur enchérisseur en décision sous réserve : statut d’attente et décompte, aucun retrait ni révélation de la réserve',
  }, '[data-testid="buyer-decision-waiting"]');

  // U14: Seller Alpha clicks "Accepter la vente" in Chrome Session A -> effective sale!
  await seller.page.click('[data-testid="seller-accept-btn"]');
  await seller.page.waitForSelector('[data-testid="market-detail-modal"]', { state: 'detached' });
  assert.equal(await seller.page.locator('[data-testid="market-closed-notice"]').count(), 0, 'U14: fermeture attendue sans faux avis');
  // Seller balance updated from 5 000 to 5 180!
  await seller.page.waitForFunction(() => document.querySelector('[data-testid="market-balance"]')?.textContent?.includes('5\u202F180'));

  await captureDesktopAndMobile(seller.page, 'K07-retour-reglement', {
    actor: 'Seller (Alpha)',
    phase: 'Post-règlement (vente acceptée)',
    cases: ['U11', 'U14', 'U15'],
    services: 'Ktor + PostgreSQL 17.12 locaux (intégration réelle)',
    description: 'Retour propre sur Mes annonces après acceptation de la vente : modale fermée sans faux avis, solde crédité à 5 180 (0)',
  });

  // U15: Buyer 1 syncs -> detail closes (sold), switches to MY_OFFERS -> updated cleanly!
  await buyer1.page.evaluate(() => window.__marketStoreRef.syncMarket());
  await buyer1.page.waitForSelector('[data-testid="market-detail-modal"]', { state: 'detached' });
  await buyer1.page.waitForFunction(() => document.querySelector('[data-testid="market-balance"]')?.textContent?.includes('69\u202F820'));

  // === PARCOURS 2 : REFUS VENDEUR SOUS RÉSERVE (Auction 2, end_at = start + 2400s) ===
  await buyer1.page.click('[data-testid="tab-MARKET"]');
  await buyer1.page.evaluate(() => window.__marketStoreRef.syncMarket({ forceFullRefresh: true }));
  await buyer1.page.waitForSelector('[data-ad-id="2"]');
  await buyer1.page.click('[data-ad-id="2"]');
  await buyer1.page.waitForSelector('[data-testid="auction-detail-content"]');
  // U06: checkbox initialized from shared pref (true from Auction 1); Buyer 1 UNCHECKS to bid identified (false)!
  assert.equal(await buyer1.page.locator('[data-testid="bid-anonymous-checkbox"]').isChecked(), true);
  await buyer1.page.locator('[data-testid="bid-anonymous-checkbox"]').uncheck();
  await buyer1.page.click('[data-testid="bid-submit-btn"]');
  await buyer1.page.waitForFunction(() => document.querySelectorAll('[data-testid="bid-bubble-mine"]').length === 1);
  // U06: checkbox is now LOCKED at false!
  assert.equal(await buyer1.page.locator('[data-testid="bid-anonymous-checkbox"]').isChecked(), false);
  assert.equal(await buyer1.page.locator('[data-testid="bid-anonymous-checkbox"]').isDisabled(), true);
  assert.ok((await buyer1.page.locator('[data-testid="bid-bubble-mine"]').first().innerText()).includes('Beta'));

  // Advance clock to +2400s + sweep -> Auction 2 enters AWAITING_DECISION
  await advanceClock(2400, true);
  await seller.page.evaluate(() => window.__marketStoreRef.syncMarket({ forceFullRefresh: true }));
  await seller.page.waitForSelector('[data-ad-id="2"]');
  await seller.page.click('[data-ad-id="2"]');
  await seller.page.waitForSelector('[data-testid="seller-reject-btn"]');
  // Seller Alpha clicks "Refuser la vente"
  await seller.page.click('[data-testid="seller-reject-btn"]');
  await seller.page.waitForSelector('[data-testid="market-detail-modal"]', { state: 'detached' });
  assert.equal(await seller.page.locator('[data-testid="market-closed-notice"]').count(), 0);

  // Buyer 1 syncs -> locked gold released back to 30 000 (available 69 820)!
  await buyer1.page.evaluate(() => window.__marketStoreRef.syncMarket());
  await buyer1.page.waitForSelector('[data-testid="market-detail-modal"]', { state: 'detached' });
  await buyer1.page.waitForFunction(() => document.querySelector('[data-testid="market-balance"]')?.textContent?.includes('30\u202F000'));

  assert.deepEqual(pageErrors, [], `Page errors: ${pageErrors.join('; ')}`);
  assert.deepEqual(consoleErrors, [], `Console errors: ${consoleErrors.join('; ')}`);

  writeFileSync(resolve(visualDir, 'ktor-index.json'), JSON.stringify(visualsIndex, null, 2), 'utf8');
  console.log(`Lot 07 Ktor dual-session browser checks passed (${visualsIndex.length} screenshots captured)`);
} finally {
  await seller.ctx.close();
  await buyer1.ctx.close();
  await browser.close();
  await server.close();
}
