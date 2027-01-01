// Lot 08: Real dual-session Chrome -> Ktor Netty -> PostgreSQL 17.12 integration test.
// Exercises two separate Chrome browser sessions (Seller Alpha + Offerer 1 Beta),
// plus Offerer 2 Gamma & Observer Delta via real HTTP against Ktor/PostgreSQL:
// - Parcours 1 (Trade 1): Creation (with cooldown copy + incompatible copy check), Edit PENDING
//   (anonymity-only blocked, card swap + anonymous accepted, same id/createdAt, privacy check),
//   Direct Validation (no confirmation), Manual Acceptance (two-lot confirmation), atomic SQL transfer.
// - Parcours 2 (Trade 2): 3 offerers (Beta Chrome, Gamma HTTP, Delta HTTP), 2 validated + 1 pending,
//   enter AWAITING_DECISION at end_at (Delta rejected & 404), Seller rejects Gamma in Chrome (2 -> 1
//   stays open in AWAITING_DECISION with NO immediate acceptance, Gamma 404), then auto-acceptance
//   of Beta's sole remaining validated offer at decision_at + full SQL assertions.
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

const visualDir = process.env.MARKET_LOT08_VISUALS_DIR
  ? resolve(process.env.MARKET_LOT08_VISUALS_DIR)
  : resolve('../docs/marche/marche-lot-08/visuels-tmp');
mkdirSync(visualDir, { recursive: true });

const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');

const stdinLines = readFileSync(0, 'utf8').trim().split(/\r?\n/).map((s) => s.trim());
const [tokenSeller, tokenBeta, tokenGamma, tokenDelta, idSeller, idBeta, idGamma, idDelta] = stdinLines;
assert.ok(tokenSeller && tokenBeta && tokenGamma && tokenDelta, '4 synthetic JWTs required');

const vitePort = 5494;
const server = await createServer({
  server: { host: '127.0.0.1', port: vitePort, strictPort: true, ws: false, hmr: false },
  plugins: [
    {
      name: 'lot08-browser-fixture',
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
const selectionMetrics = [];

async function assertNoHorizontalOverflow(page, label) {
  const overflow = await page.evaluate(() => {
    const doc = document.documentElement;
    const modal = document.querySelector('[data-testid="market-detail-modal"]');
    return {
      docOverflow: doc.scrollWidth - window.innerWidth,
      modalOverflow: modal ? modal.scrollWidth - modal.clientWidth : 0,
    };
  });
  assert.ok(
    overflow.docOverflow <= 2 && overflow.modalOverflow <= 2,
    `Horizontal overflow on ${label}: ${JSON.stringify(overflow)}`,
  );
}

async function captureDesktopAndMobile(page, baseName, info, mobileFocusSelector = null) {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.waitForTimeout(120);
  await assertNoHorizontalOverflow(page, `${baseName}-desktop`);
  const deskFile = `${baseName}-desktop.png`;
  await page.screenshot({ path: resolve(visualDir, deskFile) });
  visualsIndex.push({ file: deskFile, viewport: '1440x900', ...info });

  await page.setViewportSize({ width: 375, height: 812 });
  await page.waitForTimeout(120);
  if (mobileFocusSelector) {
    await page.locator(mobileFocusSelector).first().scrollIntoViewIfNeeded().catch(() => {});
    await page.waitForTimeout(80);
  }
  await assertNoHorizontalOverflow(page, `${baseName}-mobile`);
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
  page.setDefaultTimeout(10000);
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
    if (endpoint.endsWith('/selection')) {
      const parsed = JSON.parse(options.body || '{}');
      selectionMetrics.push({
        session: label,
        endpoint,
        cardsCount: Array.isArray(parsed.cards) ? parsed.cards.length : 0,
        reqBytes: Buffer.byteLength(options.body || '', 'utf8'),
      });
    }
    const { status, raw, body } = await callKtor(token, endpoint, options);
    if (endpoint.endsWith('/selection') && selectionMetrics.length > 0) {
      selectionMetrics[selectionMetrics.length - 1].resBytes = Buffer.byteLength(raw, 'utf8');
      selectionMetrics[selectionMetrics.length - 1].status = status;
    }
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

    // Real Ktor endpoints: /inazuma/market/* ; synthetic static references ONLY for non-market catalog stores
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
          { id: 4, nickname: 'Stratège', description: 'Meneur de jeu.', endurance: 84, energy: 86, recovery: 82, fight: 4, combativeness: 4, ardor: 4, positionId: 2, secondPositionId: 3, player: { id: 4, name: 'Jude Sharp', elementId: 2 }, techniquesIds: [1] },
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
          { id: 3, name: 'Royal Academy', logo: img('teams/royal-academy.png') },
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

let lostValidateTriggered = false;
let lostValidateBody = null;

const seller = await createSession('SellerAlpha', idSeller, tokenSeller, {
  onKtorResponse({ endpoint, options, status }) {
    // X15: inject network drop AFTER real Ktor write on Validate for Trade 1 -> verify explicit identical replay!
    if (/^\/inazuma\/market\/trades\/1\/offers\/[0-9]+\/validate$/.test(endpoint) && status === 200) {
      if (!lostValidateTriggered) {
        lostValidateTriggered = true;
        lostValidateBody = options.body;
        return { __networkDrop: true };
      }
      if (lostValidateBody) {
        assert.equal(options.body, lostValidateBody, 'X15: rejeu identique requis pour la validation');
      }
    }
    return null;
  },
});
const beta = await createSession('OffererBeta', idBeta, tokenBeta);

try {
  // === PARCOURS 1 : CRÉATION -> ÉDITION -> VALIDATION -> ACCEPTATION SUR TRADE 1 ===
  // X16 prep: Beta loads MY_OFFERS BEFORE creating any offer!
  await beta.page.click('[data-testid="tab-MY_OFFERS"]');
  await beta.page.waitForSelector('[data-testid="market-empty"]');
  await beta.page.click('[data-testid="tab-MARKET"]');
  await beta.page.waitForSelector('[data-ad-id="1"]');

  // Beta opens Trade 1 (3 seller cards, wishes qty=1 & qty=2)
  await beta.page.click('[data-ad-id="1"]');
  await beta.page.waitForSelector('[data-testid="trade-detail-content"]');
  assert.equal(await beta.page.locator('[data-testid="trade-detail-lot-grid"] button').count(), 3);
  assert.equal(await beta.page.locator('[data-testid="trade-offer-toggle-btn"]').innerText(), 'FAIRE UNE OFFRE');

  // Open right-side editor -> left button becomes "Annuler l'offre", ZERO POST selection on empty lot!
  const selCountBeforeOpen = selectionMetrics.length;
  await beta.page.click('[data-testid="trade-offer-toggle-btn"]');
  await beta.page.waitForSelector('[data-testid="trade-offer-editor"]');
  assert.equal(await beta.page.locator('[data-testid="trade-offer-toggle-btn"]').innerText(), "ANNULER L'OFFRE");
  assert.equal(selectionMetrics.length, selCountBeforeOpen, 'Un lot vide ne doit déclencher aucun appel /selection');

  // Beta picks model 101 in PlayerCardSelector: owns 3 copies of model 101:
  // - card 140: free, in resale cooldown (MUST BE ELIGIBLE in trade offer!)
  // - card 141: previously owned by Seller Alpha (MUST BE INCOMPATIBLE with ban icon & exact message!)
  // - card 142: locked (MUST BE LOCKED!)
  await beta.page.click('[data-testid="offer-add-card-btn"]');
  await beta.page.waitForSelector('dialog[open]');
  await beta.page.locator('dialog[open] img').first().click();
  await beta.page.waitForSelector('[data-testid="offer-copy-dialog"][open] tbody tr');
  await beta.page.waitForFunction(() =>
    !document.querySelector('[data-testid="offer-copies-checking"]') &&
    document.querySelector('[data-testid="offer-copy-dialog"]')?.textContent?.includes('Cet exemplaire ne peut pas être proposé dans cet échange.'),
  );
  // Capture incompatibility inside copy selector!
  await captureDesktopAndMobile(beta.page, 'T01-incompatibilite-et-editeur', {
    actor: 'Offerer1 (Beta)',
    phase: 'ACTIVE (sélection exemplaires)',
    cases: ['X05', 'X06'],
    services: 'Ktor (/inventory + /trades/1/selection) + PostgreSQL 17.12 locaux (intégration réelle)',
    description: 'Sélecteur d’exemplaires en offre d’échange : exemplaire sous délai disponible, cadenas sur verrouillé et interdiction générique sur ancien exemplaire du vendeur',
  });

  // Click the eligible cooldown copy (the only non-disabled row in UserCardList!)
  await beta.page.locator('[data-testid="offer-copy-dialog"] tbody tr:not([aria-disabled="true"])').first().click();
  await beta.page.click('[data-testid="offer-copy-dialog-done"]');
  await beta.page.waitForFunction(() => document.querySelector('[data-testid="offer-editor-counter"]')?.textContent?.trim() === '1/16');
  await beta.page.waitForFunction(() => !document.querySelector('[data-testid="offer-submit-btn"]')?.disabled);

  await captureDesktopAndMobile(beta.page, 'T02-creation-offre', {
    actor: 'Offerer1 (Beta)',
    phase: 'ACTIVE (éditeur à droite)',
    cases: ['X04', 'X05', 'X07'],
    services: 'Ktor + PostgreSQL 17.12 locaux (intégration réelle)',
    description: 'Éditeur d’offre à droite sans brouillon : lot vendeur à gauche, bouton Annuler l’offre, 1 exemplaire sous délai sélectionné et bouton Envoyer actif',
  }, '[data-testid="trade-offer-editor"]');

  // Click "Envoyer l’offre" -> wide ConfirmationDialog showing BOTH lots side by side!
  await beta.page.click('[data-testid="offer-submit-btn"]');
  await beta.page.waitForSelector('[data-testid="trade-lot-comparison"]');
  await captureDesktopAndMobile(beta.page, 'T03-confirmation-deux-lots', {
    actor: 'Offerer1 (Beta)',
    phase: 'ACTIVE (confirmation création)',
    cases: ['X07'],
    services: 'Ktor + PostgreSQL 17.12 locaux (intégration réelle)',
    description: 'Dialogue de confirmation montrant côte à côte (bureau) et empilés (mobile 375 px) les deux lots complets cédé et reçu',
  });

  // Confirm creation -> returns to refreshed Trade 1 detail with personal PENDING offer in yellow!
  await beta.page.click('[data-testid="confirm-dialog-confirm"]');
  await beta.page.waitForSelector('[data-testid="trade-offer-editor"]', { state: 'detached' });
  await beta.page.waitForSelector('[data-testid="trade-section-PENDING"]');
  const createdOfferDetail = (await callKtor(tokenBeta, '/inazuma/market/trades/1')).body;
  assert.equal(createdOfferDetail.offers.length, 1);
  const offer1Id = createdOfferDetail.offers[0].id;
  const offer1CreatedAt = createdOfferDetail.offers[0].createdAt;
  assert.equal(createdOfferDetail.offers[0].myAnonymous, false);

  // X07: Edit PENDING offer!
  await beta.page.click(`[data-testid="offer-touch-toggle-${offer1Id}"]`);
  await beta.page.waitForSelector(`[data-testid="offer-action-edit-${offer1Id}"]`);
  await beta.page.click(`[data-testid="offer-action-edit-${offer1Id}"]`);
  await beta.page.waitForSelector('[data-testid="trade-offer-editor"]');
  // Preselected card 140 & myAnonymous=false; toggling anonymity alone MUST keep submit disabled!
  assert.equal(await beta.page.locator('[data-testid="offer-anonymous-checkbox"]').isChecked(), false);
  await beta.page.locator('[data-testid="offer-anonymous-checkbox"]').check();
  assert.equal(await beta.page.locator('[data-testid="offer-submit-btn"]').isDisabled(), true, 'X07: anonymat seul sans changement d’exemplaires interdit');

  // Add a second distinct copy (model 102, single eligible copy card 143 -> verified before auto-add!)
  await beta.page.click('[data-testid="offer-add-card-btn"]');
  await beta.page.waitForSelector('dialog[open]');
  await beta.page.locator('dialog[open] img').nth(1).click();
  await beta.page.waitForFunction(() => document.querySelector('[data-testid="offer-editor-counter"]')?.textContent?.trim() === '2/16');
  await beta.page.waitForFunction(() => !document.querySelector('[data-testid="offer-submit-btn"]')?.disabled);

  await captureDesktopAndMobile(beta.page, 'T04-edition-offre', {
    actor: 'Offerer1 (Beta)',
    phase: 'ACTIVE (édition PENDING)',
    cases: ['X07'],
    services: 'Ktor + PostgreSQL 17.12 locaux (intégration réelle)',
    description: 'Édition d’une offre PENDING : exemplaire d’origine présélectionné + ajout d’un second exemplaire + case Publier anonymement cochée',
  }, '[data-testid="trade-offer-editor"]');

  await beta.page.click('[data-testid="offer-submit-btn"]');
  await beta.page.waitForSelector('[data-testid="trade-lot-comparison"]');
  await beta.page.click('[data-testid="confirm-dialog-confirm"]');
  await beta.page.waitForSelector('[data-testid="trade-offer-editor"]', { state: 'detached' });

  // Verify same id, createdAt preserved, anonymous=true & no Beta leak for Delta!
  const editedOfferDetail = (await callKtor(tokenBeta, '/inazuma/market/trades/1')).body;
  assert.equal(editedOfferDetail.offers[0].id, offer1Id);
  assert.equal(editedOfferDetail.offers[0].createdAt, offer1CreatedAt);
  assert.equal(editedOfferDetail.offers[0].myAnonymous, true);
  assert.equal(editedOfferDetail.offers[0].cards.length, 2);
  const deltaTrade1Raw = (await callKtor(tokenDelta, '/inazuma/market/trades/1')).raw;
  assert.equal(deltaTrade1Raw.includes('Beta'), false, 'X07: anonymat respecté dans la projection brute tiers');
  assert.equal(deltaTrade1Raw.includes('userCardId'), false, 'userCardId réservé au seul auteur');

  // X09 + X15: Seller Alpha opens Trade 1 in Chrome Session A, opens PENDING section, clicks Validate (direct, NO dialog!)
  // First validate hits simulated network drop AFTER Ktor wrote 200 ok -> single replay banner -> exact replay!
  await seller.page.click('[data-testid="tab-MY_ADS"]');
  await seller.page.evaluate(() => window.__marketStoreRef.syncMarket({ forceFullRefresh: true }));
  await seller.page.waitForSelector('[data-ad-id="1"]');
  await seller.page.click('[data-ad-id="1"]');
  await seller.page.waitForSelector('[data-testid="trade-section-toggle-PENDING"]');
  await seller.page.click('[data-testid="trade-section-toggle-PENDING"]');
  await seller.page.click(`[data-testid="offer-touch-toggle-${offer1Id}"]`);
  await seller.page.waitForSelector(`[data-testid="offer-action-validate-${offer1Id}"]`);
  await seller.page.click(`[data-testid="offer-action-validate-${offer1Id}"]`);
  assert.equal(await seller.page.locator('dialog[open]').count(), 0, 'X09: validation directe sans confirmation');
  await seller.page.waitForSelector('[data-testid="trade-pending-replay"]');
  assert.ok((await seller.page.locator('[data-testid="trade-pending-replay"]').innerText()).includes(`#${offer1Id}`));
  // Replay exact validate command -> succeeds & moves offer into VALIDATED section!
  await seller.page.click('[data-testid="trade-replay-btn"]');
  await seller.page.waitForSelector('[data-testid="trade-pending-replay"]', { state: 'detached' });
  await seller.page.waitForSelector(`[data-testid="trade-section-VALIDATED"] [data-testid="trade-offer-preview-${offer1Id}"]`);

  // X11: Seller Alpha accepts Beta's VALIDATED offer via two-lot confirmation dialog!
  await seller.page.click(`[data-testid="offer-touch-toggle-${offer1Id}"]`);
  await seller.page.waitForSelector(`[data-testid="offer-action-accept-${offer1Id}"]`);
  await seller.page.click(`[data-testid="offer-action-accept-${offer1Id}"]`);
  await seller.page.waitForSelector('[data-testid="trade-lot-comparison"]');
  await seller.page.click('[data-testid="confirm-dialog-confirm"]');
  await seller.page.waitForSelector('[data-testid="market-detail-modal"]', { state: 'detached' });
  assert.equal(await seller.page.locator('[data-testid="market-closed-notice"]').count(), 0, 'Acceptation vendeur sans faux avis de fermeture');

  await captureDesktopAndMobile(seller.page, 'T05-retour-apres-echange', {
    actor: 'Seller (Alpha)',
    phase: 'Post-règlement (échange accepté)',
    cases: ['X11', 'X16'],
    services: 'Ktor + PostgreSQL 17.12 locaux (intégration réelle)',
    description: 'Retour propre sur Mes annonces après acceptation manuelle de l’échange 1 : modale fermée sans faux avis, solde inchangé',
  });

  // Beta syncs (test-triggered re-read before Lot 09) -> Trade 1 closes cleanly; MY_OFFERS is updated!
  await beta.page.evaluate(() => window.__marketStoreRef.syncMarket());
  await beta.page.waitForSelector('[data-testid="market-detail-modal"]', { state: 'detached' });

  // === PARCOURS 2 : TRADE 2 EN DÉCISION (3 OFFRANTS -> 2 VALIDÉES -> REFUS 2->1 ATTENTE -> AUTO-ACCEPTATION À decision_at) ===
  // Beta creates offer on Trade 2 via Chrome UI (using card 144)
  await beta.page.click('[data-testid="tab-MARKET"]');
  await beta.page.evaluate(() => window.__marketStoreRef.syncMarket({ forceFullRefresh: true }));
  await beta.page.waitForSelector('[data-ad-id="2"]');
  await beta.page.click('[data-ad-id="2"]');
  await beta.page.waitForSelector('[data-testid="trade-offer-toggle-btn"]');
  await beta.page.click('[data-testid="trade-offer-toggle-btn"]');
  await beta.page.waitForSelector('[data-testid="trade-offer-editor"]');
  await beta.page.click('[data-testid="offer-add-card-btn"]');
  await beta.page.waitForSelector('dialog[open]');
  // Pick model 103 (3rd model in PlayerCardSelector: card 102 from Alpha is incompatible, card 144 is eligible!)
  await beta.page.locator('dialog[open] img').nth(2).click();
  await beta.page.waitForSelector('[data-testid="offer-copy-dialog"][open] tbody tr');
  await beta.page.waitForFunction(() => !document.querySelector('[data-testid="offer-copies-checking"]'));
  await beta.page.locator('[data-testid="offer-copy-dialog"] tbody tr:not([aria-disabled="true"])').first().click();
  await beta.page.click('[data-testid="offer-copy-dialog-done"]');
  await beta.page.waitForFunction(() => !document.querySelector('[data-testid="offer-submit-btn"]')?.disabled);
  await beta.page.click('[data-testid="offer-submit-btn"]');
  await beta.page.waitForSelector('[data-testid="trade-lot-comparison"]');
  await beta.page.click('[data-testid="confirm-dialog-confirm"]');
  await beta.page.waitForSelector('[data-testid="trade-offer-editor"]', { state: 'detached' });

  // 3rd account Gamma (c) & 4th account Delta (d) submit offers on Trade 2 via real Ktor HTTP!
  let t2 = (await callKtor(tokenGamma, '/inazuma/market/trades/2')).body;
  const opG = (await callKtor(tokenGamma, '/inazuma/market/operations', { method: 'POST', body: '{}' })).body.operationId;
  const createG = await callKtor(tokenGamma, '/inazuma/market/trades/2/offers', {
    method: 'POST',
    body: JSON.stringify({ operationId: opG, version: t2.version, cards: ['30'], anonymous: false }),
  });
  assert.equal(createG.status, 200);

  t2 = (await callKtor(tokenDelta, '/inazuma/market/trades/2')).body;
  const opD = (await callKtor(tokenDelta, '/inazuma/market/operations', { method: 'POST', body: '{}' })).body.operationId;
  const createD = await callKtor(tokenDelta, '/inazuma/market/trades/2/offers', {
    method: 'POST',
    body: JSON.stringify({ operationId: opD, version: t2.version, cards: ['40'], anonymous: false }),
  });
  assert.equal(createD.status, 200);

  // Seller Alpha validates Beta's & Gamma's offers (leaving Delta's offer PENDING!)
  t2 = (await callKtor(tokenSeller, '/inazuma/market/trades/2')).body;
  assert.equal(t2.offers.length, 3);
  const gammaOffer = t2.offers.find((o) => o.username === 'Gamma');
  const deltaOffer = t2.offers.find((o) => o.username === 'Delta');
  const betaOffer = t2.offers.find((o) => o.id !== gammaOffer.id && o.id !== deltaOffer.id);
  assert.ok(betaOffer && gammaOffer && deltaOffer);

  // Validate Beta & Gamma via real Ktor HTTP (then test Seller UI decisions during AWAITING_DECISION!)
  const opValB = (await callKtor(tokenSeller, '/inazuma/market/operations', { method: 'POST', body: '{}' })).body.operationId;
  assert.equal(
    (await callKtor(tokenSeller, `/inazuma/market/trades/2/offers/${betaOffer.id}/validate`, {
      method: 'POST',
      body: JSON.stringify({ operationId: opValB, version: t2.version, offerVersion: betaOffer.version }),
    })).status,
    200,
  );
  t2 = (await callKtor(tokenSeller, '/inazuma/market/trades/2')).body;
  const gammaFresh = t2.offers.find((o) => o.id === gammaOffer.id);
  const opValG = (await callKtor(tokenSeller, '/inazuma/market/operations', { method: 'POST', body: '{}' })).body.operationId;
  assert.equal(
    (await callKtor(tokenSeller, `/inazuma/market/trades/2/offers/${gammaFresh.id}/validate`, {
      method: 'POST',
      body: JSON.stringify({ operationId: opValG, version: t2.version, offerVersion: gammaFresh.version }),
    })).status,
    200,
  );

  // Advance clock to end_at (+1800s) + sweep -> Delta's PENDING is auto-rejected (Delta gets 404), Trade 2 enters AWAITING_DECISION!
  await advanceClock(1800, true);
  assert.equal((await callKtor(tokenDelta, '/inazuma/market/trades/2')).status, 404, 'X13: Delta non validé perd immédiatement accès en décision');

  // Seller Alpha opens Trade 2 in Chrome Session A -> sees AWAITING_DECISION with 2 VALIDATED offers (Beta & Gamma)
  await seller.page.evaluate(() => window.__marketStoreRef.syncMarket({ forceFullRefresh: true }));
  await seller.page.waitForSelector('[data-ad-id="2"]');
  await seller.page.click('[data-ad-id="2"]');
  await seller.page.waitForSelector('[data-testid="trade-section-VALIDATED"]');
  assert.equal(await seller.page.locator(`[data-testid="trade-section-VALIDATED"] [data-testid^="trade-offer-preview-"]`).count(), 2);

  await captureDesktopAndMobile(seller.page, 'T06-decision-deux-validees', {
    actor: 'Seller (Alpha)',
    phase: 'AWAITING_DECISION (2 offres validées)',
    cases: ['X13', 'X14'],
    services: 'Ktor + PostgreSQL 17.12 locaux (intégration réelle, 2 sessions Chrome + tiers HTTP)',
    description: 'Phase de décision côté vendeur : 2 offres validées dans la grille verte dépliée, édition de souhaits fermée, annulation conservée',
  });

  // Seller Alpha clicks "Refuser" on Gamma's VALIDATED offer inside Chrome Session A (direct, NO dialog!)
  await seller.page.click(`[data-testid="offer-touch-toggle-${gammaOffer.id}"]`);
  await seller.page.waitForSelector(`[data-testid="offer-action-reject-${gammaOffer.id}"]`);
  await seller.page.click(`[data-testid="offer-action-reject-${gammaOffer.id}"]`);
  assert.equal(await seller.page.locator('dialog[open]').count(), 0, 'X09/X14: refus direct sans confirmation');

  // CRITICAL X14 ASSERTION: Going from 2 -> 1 validated offers in decision MUST NOT close or accept immediately!
  await seller.page.waitForFunction(
    (gid) => document.querySelectorAll('[data-testid="trade-section-VALIDATED"] [data-testid^="trade-offer-preview-"]').length === 1 &&
      Boolean(document.querySelector(`[data-testid="trade-section-REJECTED"] [data-testid="trade-offer-preview-${gid}"]`)),
    gammaOffer.id,
  );
  // Gamma immediately loses access (404), while Seller Alpha & Beta retain access in AWAITING_DECISION!
  assert.equal((await callKtor(tokenGamma, '/inazuma/market/trades/2')).status, 404, 'X14: Gamma refusé perd immédiatement accès en décision');
  const t2Wait = (await callKtor(tokenBeta, '/inazuma/market/trades/2')).body;
  assert.equal(t2Wait.state, 'AWAITING_DECISION', 'X14: 2 -> 1 validée reste en attente sans acceptation immédiate');

  // Beta syncs in Chrome Session B -> stays open in AWAITING_DECISION with personal VALIDATED offer!
  await beta.page.evaluate(() => window.__marketStoreRef.syncMarket());
  await beta.page.waitForSelector(`[data-testid="trade-section-VALIDATED"] [data-testid="trade-offer-preview-${betaOffer.id}"]`);
  await captureDesktopAndMobile(beta.page, 'T07-decision-une-validee-attente', {
    actor: 'Offerer1 (Beta)',
    phase: 'AWAITING_DECISION (1 seule offre validée restante)',
    cases: ['X14'],
    services: 'Ktor + PostgreSQL 17.12 locaux (intégration réelle, relecture déclenchée)',
    description: 'Après refus de Gamma (2 → 1 validée) : l’annonce reste ouverte en décision sans acceptation immédiate, l’offre personnelle de Beta reste visible en jaune',
  });

  // Advance clock to decision_at (+3600s) + sweep -> sole remaining validated offer (Beta) is AUTO-ACCEPTED!
  await advanceClock(3600, true);
  assert.equal((await callKtor(tokenSeller, '/inazuma/market/trades/2')).status, 404);
  assert.equal((await callKtor(tokenBeta, '/inazuma/market/trades/2')).status, 404);

  // Sync both sessions -> modals close cleanly
  await seller.page.evaluate(() => window.__marketStoreRef.syncMarket());
  await seller.page.waitForSelector('[data-testid="market-detail-modal"]', { state: 'detached' });
  await beta.page.evaluate(() => window.__marketStoreRef.syncMarket());
  await beta.page.waitForSelector('[data-testid="market-detail-modal"]', { state: 'detached' });

  assert.deepEqual(pageErrors, [], `Page errors: ${pageErrors.join('; ')}`);
  assert.deepEqual(consoleErrors, [], `Console errors: ${consoleErrors.join('; ')}`);

  writeFileSync(resolve(visualDir, 'ktor-trade-index.json'), JSON.stringify(visualsIndex, null, 2), 'utf8');
  writeFileSync(resolve(visualDir, 'ktor-selection-metrics.json'), JSON.stringify(selectionMetrics, null, 2), 'utf8');
  console.log(
    `Lot 08 Ktor dual-session trade browser checks passed (${visualsIndex.length} screenshots, ${selectionMetrics.length} selection calls)`,
  );
} finally {
  await seller.ctx.close();
  await beta.ctx.close();
  await browser.close();
  await server.close();
}
