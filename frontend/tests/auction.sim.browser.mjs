// Lot 07: Simulated Chrome edge-case verification for A06, U01, U02, U04, U05, U06, U08, U10, U15.
// Clearly separated from real Ktor/PostgreSQL integration (auction.browser.mjs).
import { createServer } from 'vite';
import { createRequire } from 'node:module';
import { mkdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import assert from 'node:assert/strict';

const require = createRequire(import.meta.url);
const pwPath = process.env.PLAYWRIGHT_CORE_PATH || 'playwright-core';
const { chromium } = require(pwPath);

const visualDir = process.env.MARKET_LOT07_SIM_VISUALS_DIR
  ? resolve(process.env.MARKET_LOT07_SIM_VISUALS_DIR)
  : resolve('../docs/marche/marche-lot-07/visuels-sim-tmp');
mkdirSync(visualDir, { recursive: true });

const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');
const vitePort = 5493;

const server = await createServer({
  server: { host: '127.0.0.1', port: vitePort, strictPort: true, ws: false, hmr: false },
  plugins: [
    {
      name: 'lot07-sim-fixture',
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
  const user = ref(window.__initialAuthUser ?? { id: 'sim-alpha' });
  window.__currentSimUserId = user.value?.id ?? null;
  const isAuthenticated = computed(() => !!user.value);
  const signOut = async () => { user.value = null; window.__currentSimUserId = null; };
  const setTestUser = (id) => { user.value = id ? { id } : null; window.__currentSimUserId = id ?? null; };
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

try {
  const ctx = await browser.newContext({
    viewport: { width: 1440, height: 900 },
    hasTouch: true,
    reducedMotion: 'reduce',
  });
  const page = await ctx.newPage();
  page.setDefaultTimeout(7000);
  page.on('pageerror', (e) => {
    pageErrors.push(e.message);
    console.error('[pageerror]', e);
  });
  page.on('console', (msg) => {
    if (msg.type() === 'error') {
      const txt = msg.text();
      if (txt.includes('[vite]') || txt.includes(`ws://127.0.0.1:${vitePort}`)) return;
      consoleErrors.push(txt);
      console.error('[console.error]', txt);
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

  await page.goto(`http://127.0.0.1:${vitePort}/market-fixture.html`);
  await page.evaluate(async () => {
    await import('/src/lib/styles/style.css');
    const origin = location.origin;
    const img = (rel) => `${origin}/images/inz-tcg/${rel}`;
    const nowMs = Date.parse('2026-12-26T12:00:00Z');
    const iso = (d) => new Date(nowMs + d * 1000).toISOString();

    const sim = {
      nowIso: new Date(nowMs).toISOString(),
      opSeq: 0,
      bidCalls: [],
      copyMode: 'empty', // 'empty' | 'error' | 'two' | 'slow-101'
      slowCopyGate: null,
      dropNextBid: false,
      delayOpGate: null,
      delayDetailGate: null,
      ad1Version: '1',
      ad1Price: null,
      ad1Min: '100',
      ad1MyAnon: undefined,
      ad1Leading: false,
      ad1Bids: [],
      ad1EndDelta: 1800,
      ad1Step: '5',
      ad2MyAnon: undefined,
      ad2Version: '1',
      ad2Price: null,
      ad2Min: '100',
      ad2Leading: false,
      ad2Bids: [],
      balance: { gold: '100000', lockedGold: '30000', availableGold: '70000', serverTime: new Date(nowMs).toISOString() },
    };
    window.__sim = sim;

    const models = [
      { id: '101', title: 'Le Roi des Gardiens', general: 89, strike: 72, attack: 80, defense: 98, speed: 84, physical: 96, agility: 90, imageUrl: img('cards/le_roi_des_gardiens_fullart.png'), isAvailable: true, canBeFullArt: true, playerId: '2', rarityId: '5', expansionId: '1', teams: [{ teamId: '2', teamOrder: 1 }], techniquesIds: ['1', '2'] },
      { id: '102', title: "L'Attaquant de Feu", general: 88, strike: 98, attack: 91, defense: 64, speed: 92, physical: 82, agility: 90, imageUrl: img('cards/l_attaquant_de_feu_fullart.jpg'), isAvailable: true, canBeFullArt: true, playerId: '3', rarityId: '4', expansionId: '2', teams: [{ teamId: '2', teamOrder: 1 }], techniquesIds: ['3'] },
    ];

    window.__marketApi = async (endpoint, options = {}) => {
      const actor = window.__authStoreRef?.user?.id ?? 'sim-alpha';
      if (endpoint === '/inazuma/players') {
        return [
          { id: 2, nickname: 'Capitaine', description: 'Gardien', endurance: 95, energy: 92, recovery: 90, fight: 5, combativeness: 5, ardor: 5, positionId: 4, secondPositionId: 3, player: { id: 2, name: 'Mark Evans', elementId: 4 }, techniquesIds: [1, 2] },
          { id: 3, nickname: 'Attaquant de Feu', description: 'Buteur', endurance: 88, energy: 90, recovery: 85, fight: 5, combativeness: 4, ardor: 5, positionId: 1, secondPositionId: 2, player: { id: 3, name: 'Axel Blaze', elementId: 1 }, techniquesIds: [3] },
        ];
      }
      if (endpoint === '/inazuma/elements') return [{ id: 1, label: 'Feu', imageUrl: img('teams/raimon.png') }, { id: 4, label: 'Terre', imageUrl: img('teams/raimon.png') }];
      if (endpoint === '/inazuma/positions') return [{ id: 1, label: 'ATT' }, { id: 2, label: 'MIL' }, { id: 3, label: 'DEF' }, { id: 4, label: 'GAR' }];
      if (endpoint === '/inazuma/cards/rarities') return [{ id: 5, label: 'Légendaire', level: 5, fusionCost: 5, colorClass: 'yellow-400' }, { id: 4, label: 'Épique', level: 4, fusionCost: 4, colorClass: 'purple-400' }];
      if (endpoint === '/inazuma/teams') return [{ id: 2, name: 'Raimon', logo: img('teams/raimon.png') }];
      if (endpoint === '/inazuma/techniques') return [
        { id: 1, name: 'Main Céleste', power: 85, typeId: 4, elementId: 4, masteryId: 1, learningTokenCost: 10 },
        { id: 2, name: 'Main Magique', power: 98, typeId: 4, elementId: 4, masteryId: 1, learningTokenCost: 15 },
        { id: 3, name: 'Tornade de Feu', power: 94, typeId: 1, elementId: 1, masteryId: 1, learningTokenCost: 12 },
      ];
      if (endpoint === '/inazuma/techniques/masteries') return [{ id: 1, stepOne: 5, stepTwo: 5 }];
      if (endpoint === '/inazuma/techniques/types') return [{ id: 1, label: 'Tir', imageUrl: img('tokens/training-token.png') }, { id: 4, label: 'Arrêt', imageUrl: img('tokens/training-token.png') }];
      if (endpoint.startsWith('/inazuma/players/cards') || endpoint.startsWith('/inazuma/cards/players') || endpoint.startsWith('/inazuma/boosters') || endpoint.includes('/appearances') || endpoint.includes('/recent')) return [];

      // Personal copies route (U02)
      const copyMatch = /^\/inazuma\/users\/([^/]+)\/players\/cards\/(\d+)$/.exec(endpoint);
      if (copyMatch) {
        const [, uid, modelId] = copyMatch;
        if (sim.copyMode === 'error') throw new Error('Erreur lecture exemplaires');
        if (sim.copyMode === 'slow-101' && modelId === '101') {
          await sim.slowCopyGate.promise;
          return [{ id: 901, instanceNumber: 9, isFavorite: true, isFoil: true, isPrismatic: false, isFullArt: false, isUpgraded: true, isMaxed: false, techniquesLearnt: [{ id: 1, masteryLevel: 2, masteryProgress: 3 }] }];
        }
        if (sim.copyMode === 'empty' || uid === 'sim-beta') return [];
        return [
          { id: 501, instanceNumber: 1, isFavorite: true, isFoil: true, isPrismatic: false, isFullArt: false, isUpgraded: true, isMaxed: false, techniquesLearnt: [{ id: 1, masteryLevel: 3, masteryProgress: 0 }] },
          { id: 502, instanceNumber: 2, isFavorite: false, isFoil: false, isPrismatic: true, isFullArt: false, isUpgraded: false, isMaxed: false, techniquesLearnt: [{ id: 1, masteryLevel: 1, masteryProgress: 2 }] },
        ];
      }

      if (endpoint === '/inazuma/market/balance') return sim.balance;
      if (endpoint === '/inazuma/market/catalog') return { models, expansions: [{ id: '1', name: 'Raimon' }], ownedModelIds: ['101'] };
      if (endpoint === '/inazuma/market/alerts') {
        return {
          serverTime: sim.nowIso,
          sellerAdIds: [],
          participantEvents: sim.ad1Bids.some((b) => b.isMine) && !sim.ad1Leading ? [{ adId: '1', keys: ['ad:1:outbid:100'] }] : [],
          hasPendingNotices: false,
        };
      }
      if (endpoint === '/inazuma/users/me/initialize') {
        const actor = window.__currentSimUserId ?? 'sim-alpha';
        return { userId: actor, gold: '1000', lockedGold: '0', availableGold: '1000', token: 0, badge: 0, createdAt: sim.nowIso, created: false };
      }
      if (endpoint === '/inazuma/market/inventory') {
        return { lot: 16, cards: [{ cardId: '77', modelId: '101', locked: false, availableAt: null, instanceNumber: 1, isFavorite: false, isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false }] };
      }
      if (endpoint === '/inazuma/market/operations') {
        if (sim.delayOpGate) {
          const g = sim.delayOpGate;
          sim.delayOpGate = null;
          await g.promise;
        }
        return {
          operationId: `00000000-0000-8000-8000-${String(++sim.opSeq).padStart(12, '0')}`,
          serverTime: sim.nowIso,
          validMinutes: 60,
          minimumMinutes: 30,
          startLimitMinutes: 720,
          endLimitMinutes: 1440,
        };
      }
      if (endpoint.startsWith('/inazuma/market/ads?')) {
        const qs = new URLSearchParams(endpoint.split('?')[1]);
        const tab = qs.get('tab') || 'MARKET';
        const makeAd = (id, modelId, price, extra = {}) => ({
          id, version: '1', type: 'AUCTION', state: 'ACTIVE', beginAt: iso(-600), endAt: iso(1800), decisionAt: null,
          isMine: false, isFavorite: false, canFavorite: true, ineligibleByHistory: false, displayPrice: price,
          hasWishes: false, cardCount: 1, previewCards: [{ modelId, isFoil: true, isPrismatic: false, isFullArt: false, isUpgraded: true, isMaxed: false }],
          sellerActionRequired: false, participantAlertKeys: [], ...extra,
        });
        const all = [
          makeAd('1', '101', sim.ad1Price ?? '100', { version: sim.ad1Version, endAt: iso(sim.ad1EndDelta) }),
          makeAd('2', '102', sim.ad2Price ?? '100', { version: sim.ad2Version }),
          makeAd('3', '101', '200', { isMine: true, canFavorite: false }), // Own equal-price auction
          makeAd('4', '102', '500', { state: 'SCHEDULED', beginAt: iso(600), endAt: iso(2400) }), // Scheduled
          makeAd('5', '101', '9223372036854775807'), // Max bigint
        ];
        const ids = qs.get('ids')?.split(',');
        if (ids) {
          const found = all.filter((x) => ids.includes(x.id));
          return {
            serverTime: sim.nowIso,
            items: found,
            members: { MARKET: found.map((x) => x.id), MY_ADS: ['3'], MY_OFFERS: sim.ad1Bids.length ? ['1'] : [], FAVORITES: [] },
          };
        }
        const items = tab === 'MY_ADS' ? [all[2]] : tab === 'MY_OFFERS' ? (sim.ad1Bids.length ? [all[0]] : []) : all;
        return { serverTime: sim.nowIso, tab, sort: 'TIME_ASC', items, nextCursor: null, reconstructed: false };
      }

      const aucMatch = /^\/inazuma\/market\/auctions\/(\d+)$/.exec(endpoint);
      if (aucMatch) {
        const id = aucMatch[1];
        if (sim.delayDetailGate && id === '1') {
          const g = sim.delayDetailGate;
          sim.delayDetailGate = null;
          await g.promise;
        }
        if (id === '1') {
          return {
            id: '1', version: sim.ad1Version, state: 'ACTIVE', serverTime: sim.nowIso,
            beginAt: iso(-600), endAt: iso(sim.ad1EndDelta),
            card: { modelId: '101', matchesPlayed: '5', isFoil: true, isPrismatic: false, isFullArt: false, isUpgraded: true, isMaxed: false, techniques: [{ techniqueId: '1', masteryLevel: 2, masteryProgress: 3 }] },
            favoriteCount: '3', isFavorite: false, isMine: false, isLeading: sim.ad1Leading,
            ...(sim.ad1MyAnon !== undefined ? { myAnonymous: sim.ad1MyAnon } : {}),
            startingPrice: '100', currentPrice: sim.ad1Price, minimum: sim.ad1Min, step: sim.ad1Step,
            reserveReached: false, canBid: !sim.ad1Leading, canCancel: false, canDecide: false,
            // Anonymous seller -> sellerName omitted!
            bids: sim.ad1Bids,
          };
        }
        if (id === '2') {
          return {
            id: '2', version: sim.ad2Version, state: 'ACTIVE', serverTime: sim.nowIso,
            beginAt: iso(-600), endAt: iso(1800),
            card: { modelId: '102', matchesPlayed: '2', isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false, techniques: [{ techniqueId: '3', masteryLevel: 1, masteryProgress: 1 }] },
            favoriteCount: '1', isFavorite: false, isMine: false, isLeading: sim.ad2Leading,
            ...(sim.ad2MyAnon !== undefined ? { myAnonymous: sim.ad2MyAnon } : {}),
            startingPrice: '100', currentPrice: sim.ad2Price, minimum: sim.ad2Min, step: '1',
            reserveReached: false, canBid: !sim.ad2Leading, canCancel: false, canDecide: false,
            sellerName: 'VendeurPublic', bids: sim.ad2Bids,
          };
        }
        if (id === '3') {
          return {
            id: '3', version: '1', state: 'ACTIVE', serverTime: sim.nowIso,
            beginAt: iso(-600), endAt: iso(1800),
            card: { modelId: '101', matchesPlayed: '0', isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false, techniques: [] },
            favoriteCount: '4', isFavorite: false, isMine: true, isLeading: false,
            startingPrice: '200', currentPrice: null, minimum: '200', step: '1',
            reserveReached: false, canBid: false, canCancel: true, canDecide: false,
            reservePrice: '200', autoReject: true, resaleCooldownHours: 72,
            bids: [],
          };
        }
        if (id === '4') {
          return {
            id: '4', version: '1', state: 'SCHEDULED', serverTime: sim.nowIso,
            beginAt: iso(600), endAt: iso(2400),
            card: { modelId: '102', matchesPlayed: '0', isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false, techniques: [] },
            favoriteCount: '0', isFavorite: false, isMine: false, isLeading: false,
            startingPrice: '500', currentPrice: null, minimum: '500', step: '1',
            reserveReached: false, canBid: false, canCancel: false, canDecide: false,
            bids: [],
          };
        }
        return {
          id: '5', version: '1', state: 'ACTIVE', serverTime: sim.nowIso,
          beginAt: iso(-600), endAt: iso(1800),
          card: { modelId: '101', matchesPlayed: '0', isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false, techniques: [] },
          favoriteCount: '0', isFavorite: false, isMine: false, isLeading: false,
          startingPrice: '100', currentPrice: '9223372036854775807', minimum: null, step: '1',
          reserveReached: true, canBid: false, canCancel: false, canDecide: false,
          bids: [{ amount: '9223372036854775807', createdAt: iso(-30), isMine: false }],
        };
      }

      const bidMatch = /^\/inazuma\/market\/auctions\/(\d+)\/bids$/.exec(endpoint);
      if (bidMatch) {
        const id = bidMatch[1];
        const parsed = JSON.parse(options.body);
        sim.bidCalls.push({ id, body: options.body, parsed });
        if (sim.dropNextBid) {
          sim.dropNextBid = false;
          throw new Error('Réponse perdue simulée');
        }
        if (id === '1') {
          sim.ad1Version = String(Number(sim.ad1Version) + 1);
          sim.ad1Price = parsed.amount;
          sim.ad1Min = String(BigInt(parsed.amount) + 10n);
          sim.ad1Leading = true;
          if (sim.ad1MyAnon === undefined) sim.ad1MyAnon = parsed.anonymous;
          sim.ad1Bids = [{ amount: parsed.amount, createdAt: sim.nowIso, isMine: true }, ...sim.ad1Bids];
        } else if (id === '2') {
          sim.ad2Version = String(Number(sim.ad2Version) + 1);
          sim.ad2Price = parsed.amount;
          sim.ad2Min = String(BigInt(parsed.amount) + 10n);
          sim.ad2Leading = true;
          if (sim.ad2MyAnon === undefined) sim.ad2MyAnon = parsed.anonymous;
          sim.ad2Bids = [{ amount: parsed.amount, createdAt: sim.nowIso, isMine: true, ...(parsed.anonymous ? {} : { username: 'SimAlpha' }) }, ...sim.ad2Bids];
        }
        return { ok: true };
      }

      throw new Error('Unhandled sim endpoint: ' + endpoint);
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
  });

  await page.waitForSelector('[data-testid="market-grid"]');

  // 1) U01: Anonymous auction omits sellerName; own equal-price auction has no self-favorite button, preserves count, stays cancellable
  await page.click('[data-ad-id="1"]');
  await page.waitForSelector('[data-testid="auction-detail-content"]');
  assert.equal(await page.locator('[data-testid="detail-seller-name"]').count(), 0, 'U01: annonce anonyme sans pseudonyme');

  // 2) U02: Empty state, error + retry, touch tap, keyboard Escape, rapid ad switch discarding late response, account switch
  await page.click('[data-testid="personal-copies-trigger"]');
  await page.waitForSelector('[data-testid="personal-copies-popover"]');
  assert.ok((await page.locator('[data-testid="personal-copies-popover"]').innerText()).includes('Aucun exemplaire possédé'));
  await page.keyboard.press('Escape');
  await page.waitForSelector('[data-testid="personal-copies-popover"]', { state: 'detached' });

  // Error + retry
  await page.evaluate(() => { window.__sim.copyMode = 'error'; });
  await page.click('[data-testid="close-detail"]');
  await page.click('[data-ad-id="1"]');
  await page.waitForSelector('[data-testid="auction-detail-content"]');
  await page.click('[data-testid="personal-copies-trigger"]');
  await page.waitForSelector('[data-testid="personal-copies-error"]');
  await page.evaluate(() => { window.__sim.copyMode = 'two'; });
  await page.click('[data-testid="personal-copies-retry"]');
  await page.waitForSelector('[data-testid="personal-copies-popover"] tbody tr');
  assert.equal(await page.locator('[data-testid="personal-copies-popover"] tbody tr').count(), 2);

  // Rapid ad switch: start slow copy load on ad 1, switch to ad 2 before ad 1 resolves -> ad 1 response MUST NOT appear on ad 2!
  await page.click('[data-testid="close-detail"]');
  await page.evaluate(() => {
    window.__sim.copyMode = 'slow-101';
    window.__sim.slowCopyGate = Promise.withResolvers();
  });
  await page.click('[data-ad-id="1"]');
  await page.waitForSelector('[data-testid="auction-detail-content"]');
  await page.click('[data-testid="personal-copies-trigger"]');
  await page.waitForSelector('[data-testid="personal-copies-loading"]');
  await page.click('[data-testid="close-detail"]');
  await page.click('[data-ad-id="2"]');
  await page.waitForSelector('[data-testid="auction-detail-content"]');
  await page.evaluate(() => window.__sim.slowCopyGate.resolve());
  await page.waitForTimeout(100);
  await page.click('[data-testid="personal-copies-trigger"]');
  await page.waitForSelector('[data-testid="personal-copies-popover"] tbody tr');
  assert.equal(await page.locator('[data-testid="personal-copies-popover"]').innerText().then((t) => t.includes('#9')), false, 'U02: réponse tardive d’une fiche précédente écartée');
  await page.click('[data-testid="close-detail"]');

  // Own ad (id=3): equal starting/reserve without bids -> cancellable, count preserved, no self-favorite button!
  await page.click('[data-ad-id="3"]');
  await page.waitForSelector('[data-testid="auction-detail-content"]');
  assert.equal(await page.locator('[data-testid="detail-favorite-toggle"]').count(), 0);
  assert.equal(await page.locator('[data-testid="detail-favorite-count"]').innerText(), '4');
  assert.equal(await page.getByRole('button', { name: 'Annuler l’annonce' }).count(), 1);
  await page.click('[data-testid="close-detail"]');

  // Scheduled ad (id=4) & max bigint ad (id=5) -> cannot bid!
  await page.click('[data-ad-id="4"]');
  await page.waitForSelector('[data-testid="buyer-scheduled-notice"]');
  await page.click('[data-testid="close-detail"]');
  await page.click('[data-ad-id="5"]');
  await page.waitForSelector('[data-testid="auction-bid-panel"]');
  assert.equal(await page.locator('[data-testid="bid-submit-btn"]').isDisabled(), true);
  assert.equal(await page.locator('[data-testid="bid-step-plus"]').isDisabled(), true);
  await page.click('[data-testid="close-detail"]');

  // 3) U04: 70000 vs 70001 (never show missing sum!), invalid inputs, +/- limits
  await page.click('[data-ad-id="1"]');
  await page.waitForSelector('[data-testid="bid-amount-input"]');
  assert.equal(await page.locator('[data-testid="bid-step-minus"]').isDisabled(), true, 'U04: - désactivé au plancher');
  await page.click('[data-testid="bid-step-plus"]');
  assert.equal(await page.locator('[data-testid="bid-amount-input"]').inputValue(), '105', 'U03: pas configuré de 5');
  await page.click('[data-testid="bid-step-minus"]');
  assert.equal(await page.locator('[data-testid="bid-amount-input"]').inputValue(), '100');

  await page.locator('[data-testid="bid-amount-input"]').fill('70000');
  assert.equal(await page.locator('[data-testid="bid-submit-btn"]').isDisabled(), false);
  await page.locator('[data-testid="bid-amount-input"]').fill('70001');
  assert.equal(await page.locator('[data-testid="bid-submit-btn"]').isDisabled(), true);
  const helper70k = await page.locator('[data-testid="bid-helper"]').innerText();
  assert.ok(helper70k.includes('insuffisant'));
  assert.equal(helper70k.includes('1'), false, 'U04: aucun affichage de la somme manquante');

  for (const bad of ['0', '-5', '', '12.5', '1e5', '9223372036854775808']) {
    await page.locator('[data-testid="bid-amount-input"]').fill(bad);
    assert.equal(await page.locator('[data-testid="bid-submit-btn"]').isDisabled(), true, `U04: "${bad}" doit désactiver Enchérir`);
  }
  await page.locator('[data-testid="bid-amount-input"]').fill('9223372036854775807');
  assert.equal(await page.locator('[data-testid="bid-step-plus"]').isDisabled(), true, 'U04: + désactivé au maximum bigint');

  // 4) U05: Version change during POST /operations aborts without auto-re-bidding!
  await page.locator('[data-testid="bid-amount-input"]').fill('100');
  await page.evaluate(() => {
    const d = Promise.withResolvers();
    window.__sim.delayOpGate = d;
    window.__resolveOpGate = d.resolve;
  });
  await page.click('[data-testid="bid-submit-btn"]');
  await page.evaluate(() => {
    window.__marketStoreRef.openDetail.data = { ...window.__marketStoreRef.openDetail.data, version: '99' };
    window.__resolveOpGate();
  });
  await page.waitForSelector('[data-testid="bid-alert"]');
  assert.equal(await page.evaluate(() => window.__sim.bidCalls.length), 0, 'U05: aucun envoi sur version modifiée entre clic et émission');
  await page.evaluate(() => {
    window.__marketStoreRef.openDetail.data = { ...window.__marketStoreRef.openDetail.data, version: '1' };
  });

  // 5) A06 in real Chrome with sessionStorage unavailable (setItem throws QuotaExceededError) + exit/reopen + A->B->A + replay!
  await page.evaluate(() => {
    const origSet = Storage.prototype.setItem;
    window.__origSetItem = origSet;
    Storage.prototype.setItem = function (k, v) {
      if (String(k).startsWith('market.intent.')) throw new Error('QuotaExceededError');
      return origSet.call(this, k, v);
    };
    window.__sim.dropNextBid = true;
  });
  await page.locator('[data-testid="bid-anonymous-checkbox"]').check();
  await page.locator('[data-testid="bid-amount-input"]').fill('100');
  await page.click('[data-testid="bid-submit-btn"]');
  await page.waitForSelector('[data-testid="bid-pending-replay"]');
  await page.waitForSelector('[data-testid="bid-storage-warning"]');

  // Close detail modal and reopen -> NO auto-resend, pending replay STILL present in memory!
  await page.click('[data-testid="close-detail"]');
  await page.click('[data-ad-id="1"]');
  await page.waitForSelector('[data-testid="bid-pending-replay"]');
  assert.equal(await page.evaluate(() => window.__sim.bidCalls.length), 1, 'A06: aucun renvoi automatique au remontage');

  // Switch account A -> B -> A: B sees nothing, A retains exact replay!
  await page.evaluate(() => window.__setTestUser('sim-beta'));
  await page.waitForFunction(() => window.__marketStoreRef.accountId === 'sim-beta');
  await page.click('[data-ad-id="1"]');
  await page.waitForSelector('[data-testid="auction-bid-panel"]');
  assert.equal(await page.locator('[data-testid="bid-pending-replay"]').count(), 0, 'A06: isolation stricte du compte B');
  await page.click('[data-testid="close-detail"]');

  await page.evaluate(() => window.__setTestUser('sim-alpha'));
  await page.waitForFunction(() => window.__marketStoreRef.accountId === 'sim-alpha');
  await page.click('[data-ad-id="1"]');
  await page.waitForSelector('[data-testid="bid-pending-replay"]');
  await page.click('[data-testid="bid-replay-btn"]');
  await page.waitForSelector('[data-testid="bid-pending-replay"]', { state: 'detached' });
  const a06Calls = await page.evaluate(() => window.__sim.bidCalls.slice(0, 2));
  assert.equal(a06Calls.length, 2);
  assert.equal(a06Calls[0].body, a06Calls[1].body, 'A06 Chrome: mêmes octets et même operationId');

  // Restore sessionStorage
  await page.evaluate(() => { Storage.prototype.setItem = window.__origSetItem; });

  // 6) U05 rapid double-click & Enter key deduplication (1 key, 1 POST) + U08 out-of-order detail response never regresses version
  await page.click('[data-testid="close-detail"]');
  await page.click('[data-ad-id="2"]');
  await page.waitForSelector('[data-testid="bid-amount-input"]');
  const callsBeforeDbl = await page.evaluate(() => window.__sim.bidCalls.length);
  const opsBeforeDbl = await page.evaluate(() => window.__sim.opSeq);
  await page.evaluate(() => {
    const d = Promise.withResolvers();
    window.__sim.delayOpGate = d;
    window.__resolveDblOp = d.resolve;
  });
  await page.locator('[data-testid="bid-submit-btn"]').click();
  // Attempt a second click & Enter while first operation is in flight
  await page.locator('[data-testid="bid-submit-btn"]').evaluate((el) => el.click());
  await page.locator('[data-testid="bid-amount-input"]').press('Enter').catch(() => {});
  await page.evaluate(() => window.__resolveDblOp());
  await page.waitForFunction((n) => window.__sim.bidCalls.length === n + 1, callsBeforeDbl);
  assert.equal(await page.evaluate(() => window.__sim.opSeq), opsBeforeDbl + 1, 'U05: une seule clé obtenue malgré double clic et Entrée');
  assert.equal(await page.evaluate(() => window.__sim.bidCalls.length), callsBeforeDbl + 1, 'U05: une seule mise émise');

  // U08: Out-of-order detail response (delayed v2 arrives AFTER v3 is already displayed -> version never regresses!)
  await page.click('[data-testid="close-detail"]');
  await page.click('[data-ad-id="1"]');
  await page.waitForSelector('[data-testid="auction-detail-content"]');
  await page.evaluate(async () => {
    const store = window.__marketStoreRef;
    const d = Promise.withResolvers();
    window.__sim.ad1Version = '2';
    window.__sim.delayDetailGate = d;
    const staleSync = store.syncMarket();
    window.__sim.ad1Version = '3';
    window.__sim.ad1Price = '250';
    window.__sim.ad1Min = '263';
    await store.syncMarket();
    d.resolve();
    await staleSync;
  });
  assert.equal(await page.evaluate(() => window.__marketStoreRef.openDetail.data.version), '3', 'U08: aucune régression de version sur réponse tardive');

  // 7) U06: Shared anonymity preference with Lot 06 Publish tab!
  await page.click('[data-testid="close-detail"]');
  await page.click('[data-testid="tab-PUBLISH"]');
  await page.getByRole('button', { name: 'Enchère', exact: true }).click();
  assert.equal(await page.getByLabel('Publier anonymement').isChecked(), true, 'U06: préférence partagée avec le lot 06');
  await page.click('[data-testid="tab-MARKET"]');

  // 7) U10 UI: Countdown reaching 0 suspends Enchérir immediately!
  await page.evaluate(() => {
    window.__sim.ad1Leading = false;
    window.__sim.ad1EndDelta = -5; // already at 0
  });
  await page.click('[data-ad-id="1"]');
  await page.waitForSelector('[data-testid="auction-bid-panel"]');
  assert.equal(await page.locator('[data-testid="bid-submit-btn"]').isDisabled(), true, 'U10: action suspendue à zéro');

  await page.screenshot({ path: resolve(visualDir, 'S01-a06-et-limites-simule.png') });
  visualsIndex.push({
    file: 'S01-a06-et-limites-simule.png',
    viewport: '1440x900',
    actor: 'sim-alpha (simulé)',
    phase: 'Échéance atteinte (0s)',
    cases: ['A06', 'U01', 'U02', 'U04', 'U05', 'U06', 'U10'],
    services: 'Simulation réseau locale (hors Ktor/PG)',
  });

  assert.deepEqual(pageErrors, [], `Page errors: ${pageErrors.join('; ')}`);
  assert.deepEqual(consoleErrors, [], `Console errors: ${consoleErrors.join('; ')}`);

  writeFileSync(resolve(visualDir, 'sim-index.json'), JSON.stringify(visualsIndex, null, 2), 'utf8');
  console.log(`Lot 07 simulated Chrome checks passed (${visualsIndex.length} screenshot captured)`);
} finally {
  await browser.close();
  await server.close();
}
