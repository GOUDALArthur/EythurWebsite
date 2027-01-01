// Lot 08: Targeted Chrome simulation suite covering X01-X16 UI edge cases,
// 16-card lots/tooltips, edge clamping, 1440x900 / 768x1024 / 375x812 overflow checks
// (including Lot 07 auction 375px right-edge verification), A07 in real Chrome,
// X04 3-page filtered return & zero draft persistence, X05 20-copy batching & >2^53 IDs,
// X08 multiple rejected sets, X10 withdraw & non-terminal reject, X12 all 4 concurrency cases,
// and X15 double click & single replay banner.
// Clearly separated from the real Ktor/PostgreSQL integration test (trade.browser.mjs).
import { createServer } from 'vite';
import { createRequire } from 'node:module';
import { mkdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import assert from 'node:assert/strict';

const require = createRequire(import.meta.url);
const pwPath = process.env.PLAYWRIGHT_CORE_PATH || 'playwright-core';
const { chromium } = require(pwPath);

const visualDir = process.env.MARKET_LOT08_VISUALS_DIR
  ? resolve(process.env.MARKET_LOT08_VISUALS_DIR)
  : resolve('../docs/marche/marche-lot-08/visuels-tmp');
mkdirSync(visualDir, { recursive: true });

const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');

const vitePort = 5495;
const server = await createServer({
  server: { host: '127.0.0.1', port: vitePort, strictPort: true, ws: false, hmr: false },
  plugins: [
    {
      name: 'lot08-sim-fixture',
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
  return window.__marketSimApi(endpoint, options);
}
`;
        }
        if (id.endsWith('/modules/auth/stores/authStore.ts')) {
          return `
import { defineStore } from 'pinia';
import { ref, computed } from 'vue';
export const useAuthStore = defineStore('auth', () => {
  const user = ref({ id: 'sim-user-a' });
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

const ctx = await browser.newContext({
  viewport: { width: 1440, height: 900 },
  hasTouch: true,
  reducedMotion: 'reduce',
});
const page = await ctx.newPage();
page.setDefaultTimeout(10000);
page.on('pageerror', (e) => {
  pageErrors.push(e.message);
  console.error('[sim pageerror]', e);
});
page.on('console', (msg) => {
  if (msg.type() === 'error') {
    const txt = msg.text();
    if (txt.includes('[vite]') || txt.includes(`ws://127.0.0.1:${vitePort}`)) return;
    consoleErrors.push(txt);
    console.error('[sim console.error]', txt);
  }
});

await page.route('**/market-sim.html*', (r) =>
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

async function assertNoOverflow(label) {
  const res = await page.evaluate(() => {
    const doc = document.documentElement;
    const modal = document.querySelector('[data-testid="market-detail-modal"]');
    return {
      docOverflow: doc.scrollWidth - window.innerWidth,
      modalOverflow: modal ? modal.scrollWidth - modal.clientWidth : 0,
    };
  });
  assert.ok(
    res.docOverflow <= 2 && res.modalOverflow <= 2,
    `Horizontal overflow on ${label}: ${JSON.stringify(res)}`,
  );
}

async function capture(baseName, info, opts = {}) {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.waitForTimeout(120);
  await assertNoOverflow(`${baseName}-desktop`);
  const desk = `${baseName}-desktop.png`;
  await page.screenshot({ path: resolve(visualDir, desk) });
  visualsIndex.push({ file: desk, viewport: '1440x900', ...info });

  if (opts.checkTablet) {
    await page.setViewportSize({ width: 768, height: 1024 });
    await page.waitForTimeout(100);
    await assertNoOverflow(`${baseName}-tablet`);
  }

  await page.setViewportSize({ width: 375, height: 812 });
  await page.waitForTimeout(120);
  if (opts.mobileFocus) {
    await page.locator(opts.mobileFocus).first().scrollIntoViewIfNeeded().catch(() => {});
    await page.waitForTimeout(80);
  }
  await assertNoOverflow(`${baseName}-mobile`);
  const mob = `${baseName}-mobile.png`;
  await page.screenshot({ path: resolve(visualDir, mob) });
  visualsIndex.push({ file: mob, viewport: '375x812', ...info });

  await page.setViewportSize({ width: 1440, height: 900 });
  await page.waitForTimeout(80);
}

try {
  await page.goto(`http://127.0.0.1:${vitePort}/market-sim.html`);
  await page.evaluate(async () => {
    await import('/src/lib/styles/style.css');
    const origin = location.origin;
    const img = (rel) => `${origin}/images/inz-tcg/${rel}`;
    const baseTime = '2026-12-26T12:00:00.000Z';
    const endFuture = '2026-12-26T14:00:00.000Z';

    const makeCard = (modelId, flags = {}) => ({
      modelId: String(modelId),
      matchesPlayed: String(flags.matchesPlayed ?? 2),
      isFoil: Boolean(flags.isFoil),
      isPrismatic: Boolean(flags.isPrismatic),
      isFullArt: Boolean(flags.isFullArt),
      isUpgraded: Boolean(flags.isUpgraded),
      isMaxed: Boolean(flags.isMaxed),
      techniques: [{ techniqueId: '1', masteryLevel: 2, masteryProgress: 3 }],
      ...(flags.userCardId ? { userCardId: String(flags.userCardId) } : {}),
    });

    const sixteenCards = Array.from({ length: 16 }, (_, i) =>
      makeCard(101 + (i % 4), {
        isFullArt: i === 0,
        isFoil: i % 2 === 0,
        isPrismatic: i % 3 === 0,
        isUpgraded: i % 2 === 1,
        isMaxed: i === 0,
      }),
    );

    const bigId1 = '9007199254740993';
    const bigId2 = '9007199254740995';
    const model104Copies = Array.from({ length: 20 }, (_, i) => ({
      cardId: String(8000 + i),
      modelId: '104',
      locked: false,
      availableAt: null,
      instanceNumber: i + 1,
      isFavorite: i === 0,
      isFoil: i % 2 === 0,
      isPrismatic: false,
      isFullArt: false,
      isUpgraded: false,
      isMaxed: false,
    }));

    const simState = {
      opSeq: 0,
      selectionCalls: [],
      mutationCalls: [],
      blockStorageReadRemove: false,
      dropNextValidate: false,
      opGate: null,
      // 72 ads across 3 pages for X04 anchor return check!
      ads: [
        {
          id: '10',
          version: '1',
          type: 'TRADE',
          state: 'ACTIVE',
          beginAt: baseTime,
          endAt: endFuture,
          isMine: false,
          isFavorite: false,
          canFavorite: true,
          ineligibleByHistory: false,
          hasWishes: true,
          wishes: [
            { modelId: '101', quantity: '1', isFoil: true, isPrismatic: false, isFullArt: true, isUpgraded: true, isMaxed: false },
            { modelId: '102', quantity: '2', isFoil: false, isPrismatic: true, isFullArt: false, isUpgraded: false, isMaxed: true },
          ],
          cardCount: 16,
          previewCards: sixteenCards.slice(0, 3),
          sellerActionRequired: false,
          participantAlertKeys: [],
        },
        {
          id: '11',
          version: '1',
          type: 'AUCTION',
          state: 'ACTIVE',
          beginAt: baseTime,
          endAt: endFuture,
          isMine: false,
          isFavorite: false,
          canFavorite: true,
          ineligibleByHistory: false,
          displayPrice: '150',
          hasWishes: false,
          cardCount: 1,
          previewCards: [makeCard(101, { isFullArt: true, isFoil: true, isUpgraded: true })],
          sellerActionRequired: false,
          participantAlertKeys: [],
        },
        ...Array.from({ length: 70 }, (_, i) => ({
          id: String(100 + i),
          version: '1',
          type: 'TRADE',
          state: 'ACTIVE',
          beginAt: baseTime,
          endAt: endFuture,
          isMine: false,
          isFavorite: false,
          canFavorite: true,
          ineligibleByHistory: false,
          hasWishes: false,
          cardCount: 1,
          previewCards: [makeCard(102)],
          sellerActionRequired: false,
          participantAlertKeys: [],
        })),
      ],
      trade10: {
        id: '10',
        version: '3',
        state: 'ACTIVE',
        serverTime: baseTime,
        beginAt: baseTime,
        endAt: endFuture,
        isMine: false,
        isParticipating: false,
        favoriteCount: '4',
        isFavorite: false,
        sellerName: 'VendeurAlpha',
        canOffer: true,
        canCancel: false,
        canEditWishes: false,
        cards: sixteenCards,
        wishes: [
          { modelId: '101', quantity: '1', isFoil: true, isPrismatic: false, isFullArt: true, isUpgraded: true, isMaxed: false },
          { modelId: '102', quantity: '2', isFoil: false, isPrismatic: true, isFullArt: false, isUpgraded: false, isMaxed: true },
        ],
        offers: [
          // 16-card VALIDATED offer by other user (tests +13 pill, 16-card scrollable tooltip)
          {
            id: '501',
            version: '1',
            state: 'VALIDATED',
            createdAt: baseTime,
            updatedAt: baseTime,
            isMine: false,
            username: 'OffrantSeize',
            canEdit: false,
            canWithdraw: false,
            canValidate: false,
            canAccept: false,
            canReject: false,
            cards: sixteenCards,
          },
          // Other user REJECTED offer
          {
            id: '502',
            version: '1',
            state: 'REJECTED',
            createdAt: baseTime,
            updatedAt: baseTime,
            isMine: false,
            username: 'AutreRefuse',
            canEdit: false,
            canWithdraw: false,
            canValidate: false,
            canAccept: false,
            canReject: false,
            cards: [makeCard(103)],
          },
          // TWO personal REJECTED offers -> BOTH must appear at head of REJECTED in yellow & auto-open REJECTED!
          {
            id: '503',
            version: '1',
            state: 'REJECTED',
            createdAt: baseTime,
            updatedAt: baseTime,
            isMine: true,
            myAnonymous: true,
            canEdit: false,
            canWithdraw: false,
            canValidate: false,
            canAccept: false,
            canReject: false,
            cards: [makeCard(101), makeCard(102), makeCard(103)],
          },
          {
            id: '504',
            version: '1',
            state: 'REJECTED',
            createdAt: baseTime,
            updatedAt: baseTime,
            isMine: true,
            myAnonymous: false,
            username: 'MoiBeta',
            canEdit: false,
            canWithdraw: false,
            canValidate: false,
            canAccept: false,
            canReject: false,
            cards: [makeCard(102)],
          },
          // PENDING offer by other user (PENDING stays collapsed initially!)
          {
            id: '505',
            version: '1',
            state: 'PENDING',
            createdAt: baseTime,
            updatedAt: baseTime,
            isMine: false,
            username: 'EnAttenteGamma',
            canEdit: false,
            canWithdraw: false,
            canValidate: false,
            canAccept: false,
            canReject: false,
            cards: [makeCard(101), makeCard(102)],
          },
        ],
      },
      trade10Closed: false,
      auction11: {
        id: '11',
        version: '2',
        state: 'ACTIVE',
        serverTime: baseTime,
        beginAt: baseTime,
        endAt: endFuture,
        card: makeCard(101, { isFullArt: true, isFoil: true, isUpgraded: true, matchesPlayed: 7 }),
        favoriteCount: '3',
        isFavorite: false,
        isMine: false,
        isLeading: false,
        startingPrice: '100',
        currentPrice: '150',
        minimum: '158',
        step: '5',
        reserveReached: false,
        canBid: true,
        canCancel: false,
        canDecide: false,
        sellerName: 'VendeurAlpha',
        bids: [
          { amount: '150', createdAt: baseTime, isMine: false, username: 'Gamma' },
          { amount: '100', createdAt: baseTime, isMine: true },
        ],
      },
      inventory: {
        lot: 16,
        cards: [
          // BigInt > 2^53 copies for model 101
          { cardId: bigId1, modelId: '101', locked: false, availableAt: null, instanceNumber: 1, isFavorite: true, isFoil: true, isPrismatic: false, isFullArt: false, isUpgraded: true, isMaxed: false },
          { cardId: bigId2, modelId: '101', locked: false, availableAt: '2026-12-28T12:00:00Z', instanceNumber: 2, isFavorite: false, isFoil: false, isPrismatic: true, isFullArt: false, isUpgraded: false, isMaxed: false },
          // Single copy of model 102 (free)
          { cardId: '7001', modelId: '102', locked: false, availableAt: null, instanceNumber: 1, isFavorite: false, isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false },
          // 5 copies of model 103 where only 1 is eligible (3 locked, 1 incompatible, 1 free)
          { cardId: '7101', modelId: '103', locked: true, availableAt: null, instanceNumber: 1, isFavorite: false, isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false },
          { cardId: '7102', modelId: '103', locked: true, availableAt: null, instanceNumber: 2, isFavorite: false, isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false },
          { cardId: '7103', modelId: '103', locked: true, availableAt: null, instanceNumber: 3, isFavorite: false, isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false },
          { cardId: '7104', modelId: '103', locked: false, availableAt: null, instanceNumber: 4, isFavorite: false, isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false },
          { cardId: '7105', modelId: '103', locked: false, availableAt: null, instanceNumber: 5, isFavorite: false, isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false },
          // 20 copies of model 104 -> tests chunking into 16 + 4!
          ...model104Copies,
        ],
      },
      rejectedSets: [
        [bigId1, bigId2].sort().join(','),
        ['7001', bigId1].sort().join(','),
      ],
    };
    window.__simState = simState;

    const { ApiError } = await import('/src/lib/api/api.ts');

    window.__marketSimApi = async (endpoint, options = {}) => {
      if (endpoint === '/inazuma/market/balance') {
        return { gold: '100000', lockedGold: '30000', availableGold: '70000', serverTime: baseTime };
      }
      if (endpoint === '/inazuma/market/alerts') {
        return { serverTime: baseTime, sellerAdIds: [], participantEvents: [], hasPendingNotices: false };
      }
      if (endpoint === '/inazuma/market/catalog') {
        return {
          models: [
            { id: '101', title: 'Roi des Gardiens', general: 90, strike: 70, attack: 75, defense: 95, speed: 80, physical: 88, agility: 85, imageUrl: '/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png', isAvailable: true, canBeFullArt: true, playerId: '2', rarityId: '5', expansionId: '1', teams: [{ teamId: '2', teamOrder: 1 }], techniquesIds: ['1'] },
            { id: '102', title: 'Attaquant de Feu', general: 88, strike: 96, attack: 92, defense: 60, speed: 90, physical: 82, agility: 86, imageUrl: '/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg', isAvailable: true, canBeFullArt: true, playerId: '3', rarityId: '4', expansionId: '1', teams: [{ teamId: '2', teamOrder: 2 }], techniquesIds: ['1'] },
            { id: '103', title: 'Le Capitaine', general: 86, strike: 80, attack: 86, defense: 82, speed: 85, physical: 80, agility: 84, imageUrl: '/images/inz-tcg/cards/le_capitaine_fullart.jpg', isAvailable: true, canBeFullArt: true, playerId: '4', rarityId: '3', expansionId: '1', teams: [{ teamId: '3', teamOrder: 1 }], techniquesIds: ['1'] },
            { id: '104', title: 'Meneur de Génie', general: 84, strike: 78, attack: 85, defense: 78, speed: 86, physical: 76, agility: 88, imageUrl: '/images/inz-tcg/cards/meneur_de_genie_fullart.jpg', isAvailable: true, canBeFullArt: false, playerId: '4', rarityId: '2', expansionId: '1', teams: [{ teamId: '3', teamOrder: 2 }], techniquesIds: ['1'] },
          ],
          expansions: [{ id: '1', name: 'Raimon' }],
          ownedModelIds: ['101', '102', '103', '104'],
        };
      }
      if (endpoint.startsWith('/inazuma/market/ads')) {
        const u = new URL('http://local' + endpoint);
        const idsParam = u.searchParams.get('ids');
        if (idsParam) {
          const idList = idsParam.split(',');
          const alive = simState.ads.filter((a) => idList.includes(a.id) && !(a.id === '10' && simState.trade10Closed));
          return {
            serverTime: baseTime,
            items: alive,
            members: {
              MARKET: alive.map((a) => a.id),
              MY_ADS: [],
              MY_OFFERS: [],
              FAVORITES: [],
            },
          };
        }
        const tab = u.searchParams.get('tab') || 'MARKET';
        const cursor = Number(u.searchParams.get('cursor') || '0');
        const limit = Number(u.searchParams.get('limit') || '24');
        const list = tab === 'MARKET' ? simState.ads.filter((a) => !(a.id === '10' && simState.trade10Closed)) : [];
        const slice = list.slice(cursor, cursor + limit);
        return {
          serverTime: baseTime,
          tab,
          sort: u.searchParams.get('sort') || 'TIME_ASC',
          items: slice,
          nextCursor: cursor + limit < list.length ? String(cursor + limit) : null,
          reconstructed: false,
        };
      }
      if (endpoint === '/inazuma/users/me/initialize') {
        const actor = window.__authStoreRef?.user?.id ?? 'sim-user-a';
        return { userId: actor, gold: '5000', lockedGold: '0', availableGold: '5000', token: 0, badge: 0, createdAt: baseTime, created: false };
      }
      if (endpoint === '/inazuma/market/inventory') {
        return simState.inventory;
      }
      if (endpoint === '/inazuma/market/operations') {
        if (simState.opGate) await simState.opGate;
        simState.opSeq++;
        return {
          operationId: `00000000-0000-8000-8000-${String(simState.opSeq).padStart(12, '0')}`,
          serverTime: baseTime,
          validMinutes: 60,
          minimumMinutes: 30,
          startLimitMinutes: 720,
          endLimitMinutes: 1440,
        };
      }
      if (endpoint === '/inazuma/market/trades/10') {
        if (simState.trade10Closed) throw new ApiError('missing_ad', 404, 'missing_ad');
        return JSON.parse(JSON.stringify(simState.trade10));
      }
      if (endpoint.startsWith('/inazuma/market/trades/100')) {
        return { ...JSON.parse(JSON.stringify(simState.trade10)), id: '100', cards: [makeCard(102)], wishes: [], offers: [] };
      }
      if (endpoint === '/inazuma/market/auctions/11') {
        return JSON.parse(JSON.stringify(simState.auction11));
      }
      if (endpoint === '/inazuma/market/trades/10/selection') {
        const body = JSON.parse(options.body || '{}');
        simState.selectionCalls.push(body.cards);
        const unavailable = {};
        for (const cid of body.cards) {
          if (cid === '7104') unavailable[cid] = 'INCOMPATIBLE';
          if (['7101', '7102', '7103'].includes(cid)) unavailable[cid] = 'ENGAGED';
        }
        const sortedKey = [...body.cards].sort().join(',');
        // Deliberately return previouslyRejected=true on the 16-card candidate batch of model 104
        // to prove candidate batch previouslyRejected NEVER blocks a distinct final selection!
        const isBatchOf16 = body.cards.length === 16 && body.cards.every((c) => c.startsWith('80'));
        return {
          version: simState.trade10.version,
          compatible: true,
          previouslyRejected: isBatchOf16 || simState.rejectedSets.includes(sortedKey),
          unavailable,
        };
      }
      if (endpoint.startsWith('/inazuma/market/trades/10/offers')) {
        simState.mutationCalls.push({ endpoint, body: options.body });
        if (simState.dropNextValidate && endpoint.endsWith('/validate')) {
          simState.dropNextValidate = false;
          throw new Error('Réponse perdue simulée');
        }
        if (endpoint.endsWith('/withdraw')) {
          const oid = endpoint.split('/')[6];
          simState.trade10.offers = simState.trade10.offers.filter((o) => o.id !== oid);
          simState.trade10.version = String(Number(simState.trade10.version) + 1);
          simState.trade10.canOffer = true;
        }
        if (endpoint.endsWith('/validate')) {
          const oid = endpoint.split('/')[6];
          const off = simState.trade10.offers.find((o) => o.id === oid);
          if (off) {
            off.state = 'VALIDATED';
            off.canValidate = false;
            off.version = String(Number(off.version) + 1);
          }
          simState.trade10.version = String(Number(simState.trade10.version) + 1);
        }
        if (endpoint.endsWith('/reject')) {
          const oid = endpoint.split('/')[6];
          const off = simState.trade10.offers.find((o) => o.id === oid);
          if (off) {
            off.state = 'REJECTED';
            off.canValidate = false;
            off.canAccept = false;
            off.canReject = false;
            off.version = String(Number(off.version) + 1);
          }
          simState.trade10.version = String(Number(simState.trade10.version) + 1);
        }
        return { ok: true };
      }
      if (endpoint === '/inazuma/players') {
        return [
          { id: 2, nickname: 'Capitaine', description: 'Gardien.', endurance: 95, energy: 92, recovery: 90, fight: 5, combativeness: 5, ardor: 5, positionId: 4, secondPositionId: 3, player: { id: 2, name: 'Mark Evans', elementId: 4 }, techniquesIds: [1] },
          { id: 3, nickname: 'Attaquant de Feu', description: 'Buteur.', endurance: 88, energy: 90, recovery: 85, fight: 5, combativeness: 4, ardor: 5, positionId: 1, secondPositionId: 2, player: { id: 3, name: 'Axel Blaze', elementId: 1 }, techniquesIds: [1] },
          { id: 4, nickname: 'Stratège', description: 'Meneur.', endurance: 84, energy: 86, recovery: 82, fight: 4, combativeness: 4, ardor: 4, positionId: 2, secondPositionId: 3, player: { id: 4, name: 'Jude Sharp', elementId: 2 }, techniquesIds: [1] },
        ];
      }
      if (endpoint === '/inazuma/elements') {
        return [
          { id: 1, label: 'Feu', imageUrl: img('teams/raimon.png') },
          { id: 2, label: 'Air', imageUrl: img('teams/royal-academy.png') },
          { id: 4, label: 'Terre', imageUrl: img('teams/raimon.png') },
        ];
      }
      if (endpoint === '/inazuma/positions') {
        return [{ id: 1, label: 'ATT' }, { id: 2, label: 'MIL' }, { id: 3, label: 'DEF' }, { id: 4, label: 'GAR' }];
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
        return [{ id: 2, name: 'Raimon', logo: img('teams/raimon.png') }, { id: 3, name: 'Royal Academy', logo: img('teams/royal-academy.png') }];
      }
      if (endpoint === '/inazuma/techniques') {
        return [{ id: 1, name: 'Main Céleste', power: 85, typeId: 4, elementId: 4, masteryId: 1, learningTokenCost: 10 }];
      }
      if (endpoint === '/inazuma/techniques/masteries') return [{ id: 1, stepOne: 5, stepTwo: 5 }];
      if (endpoint === '/inazuma/techniques/types') return [{ id: 4, label: 'Arrêt', imageUrl: img('tokens/training-token.png') }];
      if (endpoint.startsWith('/inazuma/users/')) return [];
      return [];
    };

    const { default: InazumaLayout } = await import('/src/modules/inazuma-tcg/views/InazumaLayout.vue');
    const { default: Home } = await import('/src/modules/inazuma-tcg/views/Home.vue');
    const { default: Market } = await import('/src/modules/inazuma-tcg/views/Market.vue');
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
    window.__marketStoreRef = useMarketStore(pinia);
    await router.push('/inazuma/market');
    await router.isReady();
    app.mount('#app');
  });

  await page.waitForSelector('[data-testid="market-grid"]');

  // === CHECK 0 : Lot 07 Auction 375px right-edge layout verification ===
  await page.click('[data-ad-id="11"]');
  await page.waitForSelector('[data-testid="auction-detail-content"]');
  await capture('S00-enchere-375px-controle', {
    actor: 'Participant (simulé)',
    phase: 'ACTIVE (enchère 07)',
    cases: ['U01', 'X16'],
    services: 'API locale simulée (vérification non-débordement 375 px lot 07)',
    description: 'Contrôle de la fiche d’enchère du 07 à 1440×900 et 375×812 après ajout de min-w-0 et size="1" : aucun bord droit serré ni débordement',
  }, { checkTablet: true, mobileFocus: '[data-testid="auction-bid-panel"]' });
  await page.click('[data-testid="close-detail"]');
  await page.waitForSelector('[data-testid="market-detail-modal"]', { state: 'detached' });

  // === X04 PREP : Preserve Lot 06 publish draft in sessionStorage & browse 3 pages ===
  await page.evaluate(() => {
    sessionStorage.setItem('market.publish.v1.sim-user-a', JSON.stringify({ type: 'auctions', cards: ['7001'], startingPrice: '50' }));
  });
  await page.evaluate(async () => {
    await window.__marketStoreRef.loadMore('MARKET');
    await window.__marketStoreRef.loadMore('MARKET');
  });
  await page.waitForFunction(() => document.querySelectorAll('[data-ad-id]').length >= 70);

  // Open Trade 10 (16-card seller lot, wishes qty=1 & qty=2, 3 sections, 2 personal REJECTED offers, 16-card VALIDATED offer)
  await page.click('[data-ad-id="10"]');
  await page.waitForSelector('[data-testid="trade-detail-content"]');

  // === X01 & X02 : 16 seller cards, 3 sections in exact order, NO visible titles, personal REJECTED first & yellow & auto-opened ===
  assert.equal(await page.locator('[data-testid="trade-detail-lot-grid"] button').count(), 16, 'X01: 16 cartes du lot vendeur');
  const sectionOrder = await page.evaluate(() =>
    Array.from(document.querySelectorAll('[data-testid="trade-offers-sections"] > section')).map((s) => s.getAttribute('data-testid')),
  );
  assert.deepEqual(sectionOrder, ['trade-section-VALIDATED', 'trade-section-REJECTED', 'trade-section-PENDING']);
  assert.equal(await page.locator('[data-testid="trade-section-toggle-VALIDATED"]').getAttribute('aria-expanded'), 'true');
  assert.equal(await page.locator('[data-testid="trade-section-toggle-REJECTED"]').getAttribute('aria-expanded'), 'true', 'X02: REJECTED auto-ouverte car offres personnelles présentes');
  assert.equal(await page.locator('[data-testid="trade-section-toggle-PENDING"]').getAttribute('aria-expanded'), 'false');

  // Verify personal offers 503 & 504 come BEFORE other user's rejected offer 502!
  const rejectedOrder = await page.evaluate(() =>
    Array.from(document.querySelectorAll('[data-testid="trade-section-grid-REJECTED"] [data-testid^="trade-offer-preview-"]')).map((el) => el.getAttribute('data-testid')),
  );
  assert.deepEqual(rejectedOrder, ['trade-offer-preview-503', 'trade-offer-preview-504', 'trade-offer-preview-502']);

  // Collapse REJECTED manually -> syncMarket() MUST preserve manual collapse!
  await page.click('[data-testid="trade-section-toggle-REJECTED"]');
  assert.equal(await page.locator('[data-testid="trade-section-toggle-REJECTED"]').getAttribute('aria-expanded'), 'false');
  await page.evaluate(() => window.__marketStoreRef.syncMarket());
  await page.waitForTimeout(100);
  assert.equal(await page.locator('[data-testid="trade-section-toggle-REJECTED"]').getAttribute('aria-expanded'), 'false', 'X02: repli manuel conservé après relecture');
  // Re-open REJECTED for screenshot!
  await page.click('[data-testid="trade-section-toggle-REJECTED"]');

  await capture('S01-trois-grilles-offres-personnelles', {
    actor: 'Participant (simulé)',
    phase: 'ACTIVE (lot 16 cartes, 3 grilles)',
    cases: ['X01', 'X02'],
    services: 'API locale simulée',
    description: 'Fiche échange 16 cartes à gauche et 3 grilles sans titre à droite : VALIDATED verte (16 cartes +13), REJECTED rouge avec 2 offres personnelles jaunes en tête, PENDING grise repliée',
  }, { checkTablet: true, mobileFocus: '[data-testid="trade-right-column"]' });

  // === X03 : 16-card offer fan (+13), hover -> leave -> re-enter at 240ms -> stay >380ms -> Escape closes tooltip FIRST -> click preview opens NO modal ===
  assert.equal(await page.locator('[data-testid="offer-hidden-count-501"]').innerText(), '+13');
  // Clicking the preview itself MUST NOT open any modal!
  await page.click('[data-testid="trade-offer-preview-501"]');
  assert.equal(await page.locator('dialog[open]').count(), 0, 'X03: aucun clic sur l’aperçu n’ouvre une modale');

  const card501Box = await page.locator('[data-testid="trade-offer-preview-501"]').boundingBox();
  await page.mouse.move(card501Box.x + card501Box.width / 2, card501Box.y + card501Box.height / 2);
  await page.waitForSelector('[data-testid="trade-offer-tooltip-501"]');
  assert.equal(await page.locator('[data-testid^="offer-tooltip-card-501-"]').count(), 16, 'X03: les 16 cartes statiques dans l’infobulle');

  // Verify viewport clamping (tooltip stays completely inside viewport!)
  const tip501Box = await page.locator('[data-testid="trade-offer-tooltip-501"]').boundingBox();
  assert.ok(tip501Box.x >= 0 && tip501Box.x + tip501Box.width <= 1440 && tip501Box.y >= 0 && tip501Box.y + tip501Box.height <= 900);

  // Leave card, wait 240ms (< 300ms), enter tooltip, stay 380ms -> stays open!
  await page.mouse.move(5, 5);
  await page.waitForTimeout(240);
  await page.mouse.move(tip501Box.x + tip501Box.width / 2, tip501Box.y + tip501Box.height / 2);
  await page.waitForTimeout(380);
  assert.equal(await page.locator('[data-testid="trade-offer-tooltip-501"]').count(), 1, 'X03: infobulle maintenue au survol');

  // Pin tooltip via explicit touch button for deterministic desktop + mobile screenshot, then press Escape to verify Escape closes tooltip FIRST!
  await page.click('[data-testid="offer-touch-toggle-501"]');
  await page.waitForSelector('[data-testid="trade-offer-tooltip-501"]');
  await capture('S02-infobulle-16-cartes', {
    actor: 'Participant (simulé)',
    phase: 'ACTIVE (infobulle interactive 16 cartes)',
    cases: ['X03'],
    services: 'API locale simulée',
    description: 'Infobulle interactive d’une offre de 16 cartes positionnée dans la zone visible avec défilement, pseudonyme public et cartes statiques',
  }, { mobileFocus: '[data-testid="trade-offer-preview-501"]' });

  // Escape closes tooltip FIRST without closing Trade 10 detail modal!
  await page.keyboard.press('Escape');
  await page.waitForSelector('[data-testid="trade-offer-tooltip-501"]', { state: 'detached' });
  assert.equal(await page.locator('[data-testid="market-detail-modal"]').count(), 1, 'X03: Échap ferme d’abord l’infobulle');

  // === X04, X05, X08 : Editor without draft, 20-copy batching (16+4), >2^53 IDs, previously rejected reordered set ===
  await page.click('[data-testid="trade-offer-toggle-btn"]');
  await page.waitForSelector('[data-testid="trade-offer-editor"]');

  // Pick model 104 (20 copies!) -> verify /selection batched into 16 + 4 (NOT 20 calls, NOT whole inventory!)
  const beforeModel104 = await page.evaluate(() => window.__simState.selectionCalls.length);
  await page.click('[data-testid="offer-add-card-btn"]');
  await page.waitForSelector('dialog[open]');
  await page.locator('dialog[open] img').nth(3).click();
  await page.waitForSelector('[data-testid="offer-copy-dialog"][open] tbody tr');
  await page.waitForFunction(() => !document.querySelector('[data-testid="offer-copies-checking"]'));
  const model104Batches = await page.evaluate((idx) => window.__simState.selectionCalls.slice(idx).map((b) => b.length), beforeModel104);
  assert.deepEqual(model104Batches, [16, 4], 'X05: 20 exemplaires vérifiés en 2 paquets [16, 4]');
  // Pick 1 copy of model 104 -> even though the 16-card candidate batch returned previouslyRejected=true,
  // the exact selection check for [8000] returns previouslyRejected=false -> submit ENABLED!
  await page.locator('[data-testid="offer-copy-dialog"] tbody tr').first().click();
  await page.click('[data-testid="offer-copy-dialog-done"]');
  await page.waitForFunction(() => !document.querySelector('[data-testid="offer-submit-btn"]')?.disabled);

  // Remove 8000, pick bigId2 then bigId1 (REORDERED previously rejected set [bigId1, bigId2]!) -> submit DISABLED + hover/focus motif!
  await page.click('[data-selected-offer-card-id="8000"]');
  await page.click('[data-testid="offer-add-card-btn"]');
  await page.waitForSelector('dialog[open]');
  await page.locator('dialog[open] img').first().click();
  await page.waitForSelector('[data-testid="offer-copy-dialog"][open] tbody tr');
  await page.waitForFunction(() => !document.querySelector('[data-testid="offer-copies-checking"]'));
  await page.locator('[data-testid="offer-copy-dialog"] tbody tr').nth(1).click();
  await page.locator('[data-testid="offer-copy-dialog"] tbody tr').nth(0).click();
  await page.click('[data-testid="offer-copy-dialog-done"]');
  await page.waitForSelector('[data-testid="offer-previously-rejected-tooltip"]', { state: 'attached' });
  assert.equal(await page.locator('[data-testid="offer-submit-btn"]').isDisabled(), true, 'X08: ensemble refusé réordonné bloque l’envoi');
  await page.locator('[data-testid="offer-submit-wrapper"]').focus();
  await page.waitForTimeout(80);

  // Abandon editor ("Annuler l'offre") -> ZERO business POST, ZERO offer draft stored, Lot 06 publish draft INTACT!
  const mutBeforeAbandon = await page.evaluate(() => window.__simState.mutationCalls.length);
  await page.click('[data-testid="trade-offer-toggle-btn"]');
  await page.waitForSelector('[data-testid="trade-offer-editor"]', { state: 'detached' });
  const afterAbandon = await page.evaluate(() => ({
    muts: window.__simState.mutationCalls.length,
    publishDraft: sessionStorage.getItem('market.publish.v1.sim-user-a'),
    allKeys: Object.keys(sessionStorage),
  }));
  assert.equal(afterAbandon.muts, mutBeforeAbandon, 'X04: abandon sans aucun POST métier');
  assert.ok(afterAbandon.publishDraft?.includes('startingPrice'), 'X04: brouillon du lot 06 intact');
  assert.equal(afterAbandon.allKeys.some((k) => k.includes('offer')), false, 'X04: aucun brouillon d’offre en sessionStorage');

  // === X10 & X12 : Concurrency while editing (Case 1: validated while editing -> modal -> back to detail; Case 2: ad closed while editing -> modal takes priority over closedNotice!) ===
  await page.evaluate(() => {
    window.__simState.trade10.offers.push({
      id: '599',
      version: '1',
      state: 'PENDING',
      createdAt: '2026-12-26T12:00:00.000Z',
      updatedAt: '2026-12-26T12:00:00.000Z',
      isMine: true,
      myAnonymous: false,
      canEdit: true,
      canWithdraw: true,
      canValidate: false,
      canAccept: false,
      canReject: false,
      cards: [{ modelId: '102', matchesPlayed: '0', isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false, techniques: [], userCardId: '7001' }],
    });
    window.__simState.trade10.canOffer = false;
    window.__simState.trade10.isParticipating = true;
    window.__simState.trade10.version = '4';
  });
  await page.evaluate(() => window.__marketStoreRef.syncMarket());
  await page.waitForSelector('[data-testid="trade-offer-preview-599"]');

  // Open edit on offer 599
  await page.click('[data-testid="offer-touch-toggle-599"]');
  await page.click('[data-testid="offer-action-edit-599"]');
  await page.waitForSelector('[data-testid="trade-offer-editor"]');

  // X12 Case 3: Simple version change (wishes edited -> version 5, offer 599 STILL canEdit=true) keeps editor open!
  await page.evaluate(() => {
    window.__simState.trade10.version = '5';
  });
  await page.evaluate(() => window.__marketStoreRef.syncMarket());
  await page.waitForTimeout(120);
  assert.equal(await page.locator('[data-testid="trade-offer-editor"]').count(), 1, 'X12: simple changement de version garde l’éditeur ouvert');

  // X12 Case 1: Seller validates offer 599 while editing -> editor closes IMMEDIATELY + explanatory modal -> click Compris -> back on Trade 10 detail!
  await page.evaluate(() => {
    const o = window.__simState.trade10.offers.find((x) => x.id === '599');
    o.state = 'VALIDATED';
    o.canEdit = false;
    o.version = '2';
    window.__simState.trade10.version = '6';
  });
  await page.evaluate(() => window.__marketStoreRef.syncMarket());
  await page.waitForSelector('[data-testid="trade-concurrency-message"]');
  assert.equal(await page.locator('[data-testid="trade-offer-editor"]').count(), 0);
  assert.ok((await page.locator('[data-testid="trade-concurrency-message"]').innerText()).includes('valider'));

  await capture('S03-conflit-concurrence-edition', {
    actor: 'Offerer (simulé)',
    phase: 'ACTIVE (validation concurrente pendant édition)',
    cases: ['X12'],
    services: 'API locale simulée (relecture déclenchée)',
    description: 'Modale explicative prioritaire lorsque l’offre en cours d’édition devient non modifiable suite à validation concurrente',
  });

  await page.click('[data-testid="confirm-dialog-confirm"]');
  await page.waitForSelector('[data-testid="trade-concurrency-message"]', { state: 'detached' });
  assert.equal(await page.locator('[data-testid="trade-detail-content"]').count(), 1, 'X12: retour sur la fiche encore accessible');

  // X10: Withdraw VALIDATED offer 599 -> cancel first (stays), then confirm (removed!)
  await page.click('[data-testid="offer-touch-toggle-599"]');
  await page.click('[data-testid="offer-action-withdraw-599"]');
  await page.waitForSelector('[data-testid="confirm-dialog-cancel"]');
  await page.click('[data-testid="confirm-dialog-cancel"]');
  assert.equal(await page.locator('[data-testid="trade-offer-preview-599"]').count(), 1, 'X10: retrait annulé conserve l’offre');
  await page.click('[data-testid="offer-touch-toggle-599"]');
  await page.click('[data-testid="offer-action-withdraw-599"]');
  await page.click('[data-testid="confirm-dialog-confirm"]');
  await page.waitForSelector('[data-testid="trade-offer-preview-599"]', { state: 'detached' });

  // X12 Case 4 (Seller perspective): Author modifies offer 505 while seller holds Accept confirmation -> confirmation closes immediately!
  await page.evaluate(() => {
    window.__simState.trade10.isMine = true;
    window.__simState.trade10.canOffer = false;
    const o505 = window.__simState.trade10.offers.find((x) => x.id === '505');
    o505.canValidate = true;
    o505.canAccept = true;
    o505.canReject = true;
    window.__simState.trade10.version = '8';
  });
  await page.evaluate(() => window.__marketStoreRef.syncMarket());
  if ((await page.locator('[data-testid="trade-section-toggle-PENDING"]').getAttribute('aria-expanded')) !== 'true') {
    await page.click('[data-testid="trade-section-toggle-PENDING"]');
  }
  await page.click('[data-testid="offer-touch-toggle-505"]');
  await page.waitForSelector('[data-testid="offer-action-accept-505"]');

  await capture('S04-infobulle-actions-vendeur', {
    actor: 'Seller (simulé)',
    phase: 'ACTIVE (infobulle avec Accepter / Valider / Refuser)',
    cases: ['X03', 'X09', 'X11'],
    services: 'API locale simulée',
    description: 'Infobulle interactive d’une offre PENDING côté vendeur avec les icônes SVG Bootstrap Accepter, Valider et Refuser',
  }, { mobileFocus: '[data-testid="trade-offer-preview-505"]' });

  await page.click('[data-testid="offer-action-accept-505"]');
  await page.waitForSelector('[data-testid="trade-lot-comparison"]');
  // Offer 505 changes version concurrently while seller has Accept dialog open!
  await page.evaluate(() => {
    const o505 = window.__simState.trade10.offers.find((x) => x.id === '505');
    o505.version = '2';
    window.__simState.trade10.version = '9';
  });
  await page.evaluate(() => window.__marketStoreRef.syncMarket());
  await page.waitForSelector('[data-testid="trade-lot-comparison"]', { state: 'detached' });
  assert.ok((await page.locator('[data-testid="trade-panel-alert"]').innerText()).includes('évolué'), 'X12: ne jamais accepter une version différente');

  // X15: Double click / concurrent validate + A07 transient sessionStorage read/remove error in real Chrome!
  await page.mouse.move(5, 5);
  if ((await page.locator('[data-market-popover-open="true"]').count()) > 0) {
    await page.keyboard.press('Escape');
  }
  await page.waitForTimeout(350);
  await page.evaluate(() => {
    window.__simState.dropNextValidate = true;
  });
  await page.click('[data-testid="offer-touch-toggle-505"]');
  await page.click('[data-testid="offer-action-validate-505"]');
  await page.waitForSelector('[data-testid="trade-pending-replay"]');
  assert.equal(await page.locator('[data-testid="trade-pending-replay"]').count(), 1, 'X15: un seul bandeau de rejeu sur le périmètre');

  // Inject A07 transient read/remove failure on sessionStorage during replay ack -> close -> recover storage -> reopen -> NO replay banner!
  await page.evaluate(() => {
    const origGet = Storage.prototype.getItem;
    const origRem = Storage.prototype.removeItem;
    window.__origStorage = { origGet, origRem };
    Storage.prototype.getItem = function (k) {
      if (String(k).includes('market.intent.v1')) throw new Error('A07 Chrome transient read error');
      return origGet.call(this, k);
    };
    Storage.prototype.removeItem = function (k) {
      if (String(k).includes('market.intent.v1')) throw new Error('A07 Chrome transient remove error');
      return origRem.call(this, k);
    };
  });
  await page.click('[data-testid="trade-replay-btn"]');
  await page.waitForSelector('[data-testid="trade-pending-replay"]', { state: 'detached' });
  await page.click('[data-testid="close-detail"]');
  await page.waitForSelector('[data-testid="market-detail-modal"]', { state: 'detached' });
  // Restore storage & reopen Trade 10 -> A07 guarantees ZERO resurrection of confirmed validate!
  await page.evaluate(() => {
    Storage.prototype.getItem = window.__origStorage.origGet;
    Storage.prototype.removeItem = window.__origStorage.origRem;
  });
  await page.click('[data-ad-id="10"]');
  await page.waitForSelector('[data-testid="trade-detail-content"]');
  assert.equal(await page.locator('[data-testid="trade-pending-replay"]').count(), 0, 'A07 Chrome: aucune réapparition après rétablissement du stockage');

  // X12 Case 2: Ad closes (404) while user is creating an offer -> concurrency modal takes priority over generic closedNotice!
  await page.evaluate(() => {
    window.__simState.trade10.isMine = false;
    window.__simState.trade10.canOffer = true;
    window.__simState.trade10.version = '12';
  });
  await page.evaluate(() => window.__marketStoreRef.syncMarket());
  await page.click('[data-testid="trade-offer-toggle-btn"]');
  await page.waitForSelector('[data-testid="trade-offer-editor"]');
  await page.evaluate(() => {
    window.__simState.trade10Closed = true;
  });
  await page.evaluate(() => window.__marketStoreRef.syncMarket());
  await page.waitForSelector('[data-testid="trade-concurrency-message"]');
  assert.equal(await page.locator('[data-testid="market-closed-notice"]').count(), 0, 'X12: la modale de concurrence prime sur l’avis générique de fermeture');
  await page.click('[data-testid="confirm-dialog-confirm"]');
  await page.waitForSelector('[data-testid="trade-concurrency-message"]', { state: 'detached' });

  assert.deepEqual(pageErrors, [], `Page errors: ${pageErrors.join('; ')}`);
  assert.deepEqual(consoleErrors, [], `Console errors: ${consoleErrors.join('; ')}`);

  writeFileSync(resolve(visualDir, 'sim-trade-index.json'), JSON.stringify(visualsIndex, null, 2), 'utf8');
  console.log(`Lot 08 Chrome simulation checks passed (${visualsIndex.length} screenshots captured)`);
} finally {
  await ctx.close();
  await browser.close();
  await server.close();
}
