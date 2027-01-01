// Automated browser verification and real visual capture for Lot 05 (N01-N15).
// Uses local Vite dev server, repository assets, and Chrome via playwright-core (offline).
import { createServer } from 'vite';
import { createRequire } from 'node:module';
import { mkdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import assert from 'node:assert/strict';

const require = createRequire(import.meta.url);
const pwPath = process.env.PLAYWRIGHT_CORE_PATH || 'playwright-core';
const { chromium } = require(pwPath);

const visualDir = process.env.MARKET_VISUALS_DIR
  ? resolve(process.env.MARKET_VISUALS_DIR)
  : resolve('../docs/marche/marche-lot-05/visuels-tmp');
mkdirSync(visualDir, { recursive: true });

const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');

const server = await createServer({
  server: { host: '127.0.0.1', port: 5491, strictPort: true, ws: false, hmr: false },
  plugins: [
    {
      name: 'market-browser-fixture',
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
  const user = ref(window.__initialAuthUser ?? { id: 'acct-alpha' });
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

try {
  const context = await browser.newContext({
    viewport: { width: 1440, height: 900 },
    hasTouch: true,
    reducedMotion: 'reduce',
  });
  const page = await context.newPage();
  page.setDefaultTimeout(6000);

  const pageErrors = [];
  const consoleErrors = [];
  page.on('pageerror', (e) => {
    pageErrors.push(e.message);
    console.error('[pageerror]', e);
  });
  page.on('console', (msg) => {
    if (msg.type() === 'error') {
      const txt = msg.text();
      if (txt.includes('[vite] failed to connect to websocket') || txt.includes('ws://127.0.0.1:5491')) return;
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

  // Serve real repository images under /images/inz-tcg/**
  await page.route('**/images/inz-tcg/**', (route) => {
    const url = new URL(route.request().url());
    const rel = url.pathname.replace(/^\/images\/inz-tcg\//, '');
    return route.fulfill({ path: resolve(assetsRoot, rel) });
  });

  async function capture(fileName, info) {
    const fullPath = resolve(visualDir, fileName);
    await page.screenshot({ path: fullPath, fullPage: info.fullPage ?? false });
    visualsIndex.push({ file: fileName, ...info });
  }

  const port = process.env.MARKET_KTOR_PORT;
  const integrationCalls = [];
  let lost;
  let tokenA = '';
  let tokenASub = '';
  let tokenB = '';
  if (port) {
    assert.match(port, /^[0-9]+$/);
    const lines = (await import('node:fs')).readFileSync(0, 'utf8').trim().split(/\r?\n/);
    tokenA = lines[0].trim();
    tokenASub = JSON.parse(Buffer.from(tokenA.split('.')[1], 'base64url').toString('utf8')).sub;
    tokenB = (lines[1] || '').trim();
    const callKtor = async (tok, endpoint, options = {}) => {
      assert.ok(endpoint.startsWith('/inazuma/market/') || endpoint === '/inazuma/users/me/initialize');
      const response = await fetch(`http://127.0.0.1:${port}/api${endpoint}`, {
        method: options.method || 'GET',
        body: options.body,
        headers: { Authorization: 'Bearer ' + tok, 'Content-Type': 'application/json' },
        redirect: 'error',
      });
      const body = await response.json();
      return { status: response.status, body };
    };
    await page.exposeFunction('localMarket', async (endpoint, options) => {
      const { status, body } = await callKtor(tokenA, endpoint, options);
      integrationCalls.push({ method: options.method || 'GET', endpoint, status });
      if (status !== 200) {
        return { __httpError: true, status, code: body.code, message: body.error || 'Opération indisponible' };
      }
      if (options.method === 'POST' && !endpoint.endsWith('/operations') && endpoint !== '/inazuma/users/me/initialize') {
        assert.deepEqual(body, { ok: true });
        const data = JSON.parse(options.body);
        console.log('P06', endpoint, JSON.stringify({ ...data, operationId: undefined }));
        if (endpoint.endsWith('/auctions') && data.startingPrice === '9007199254740993') {
          if (!lost) {
            lost = options.body;
            throw Error('Perte simulée après réponse Ktor');
          }
          assert.equal(options.body, lost);
        }
        if (data.cards) {
          assert.equal(typeof data.durationMinutes, 'number');
          assert.ok(data.cards.every((id) => typeof id === 'string'));
        }
      }
      return body;
    });
    await page.exposeFunction('localMarketSecondAccount', async (endpoint, options) => {
      assert.ok(tokenB, 'Second account JWT required');
      const { status, body } = await callKtor(tokenB, endpoint, options);
      assert.equal(status, 200, `Second account ${endpoint}: ${JSON.stringify(body)}`);
      return body;
    });
  }

  async function waitTabSettled(tabId) {
    await page.waitForSelector(`[data-testid="tab-${tabId}"][aria-selected="true"]`);
    await page.evaluate(async (expectedId) => {
      const tabs = [...document.querySelectorAll('[role="tab"]')];
      for (const t of tabs) {
        const isExpected = t.dataset.testid === `tab-${expectedId}`;
        if (t.getAttribute('aria-selected') !== String(isExpected)) {
          throw new Error(`Unexpected aria-selected on ${t.dataset.testid}`);
        }
      }
      await Promise.all(
        tabs.flatMap((t) => t.getAnimations().map((a) => a.finished.catch(() => {}))),
      );
      await new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r)));
    }, tabId);
  }

  async function mountMarketApp(targetPage, initialRoute = '/inazuma/home') {
    await targetPage.evaluate(async ({ startRoute, initialUserId }) => {
      if (initialUserId) {
        window.__initialAuthUser = { id: initialUserId };
      }
      await import('/src/lib/styles/style.css');
      const origin = location.origin;
      const img = (rel) => `${origin}/images/inz-tcg/${rel}`;

    const catalogModels = [
      {
        id: '101', title: 'Le Roi des Gardiens', general: 89, strike: 72, attack: 80, defense: 98, speed: 84, physical: 96, agility: 90,
        imageUrl: img('cards/le_roi_des_gardiens_fullart.png'), isAvailable: true, canBeFullArt: true, playerId: '2', rarityId: '5', expansionId: '1',
        teams: [{ teamId: '2', teamOrder: 1 }, { teamId: '3', teamOrder: 2 }], techniquesIds: ['1', '2'],
      },
      {
        id: '102', title: "L'Attaquant de Feu", general: 88, strike: 98, attack: 91, defense: 64, speed: 92, physical: 82, agility: 90,
        imageUrl: img('cards/l_attaquant_de_feu_fullart.jpg'), isAvailable: true, canBeFullArt: true, playerId: '3', rarityId: '4', expansionId: '2',
        teams: [{ teamId: '2', teamOrder: 1 }], techniquesIds: ['3'],
      },
      {
        id: '103', title: 'Le Capitaine (Homonyme)', general: 83, strike: 75, attack: 84, defense: 86, speed: 82, physical: 85, agility: 83,
        imageUrl: img('cards/le_capitaine_fullart.jpg'), isAvailable: false, canBeFullArt: true, playerId: '4', rarityId: '3', expansionId: '3',
        teams: [{ teamId: '3', teamOrder: 1 }], techniquesIds: ['1'],
      },
      {
        id: '104', title: 'Meneur Sans Rareté', general: 79, strike: 74, attack: 83, defense: 76, speed: 85, physical: 72, agility: 84,
        imageUrl: img('cards/meneur_de_genie_fullart.jpg'), isAvailable: true, canBeFullArt: false, playerId: '2', rarityId: null, expansionId: '2',
        teams: [{ teamId: '2', teamOrder: 1 }], techniquesIds: ['2'],
      },
      {
        id: '105', title: "L'Ouragan (Absent)", general: 82, strike: 86, attack: 84, defense: 70, speed: 94, physical: 74, agility: 88,
        imageUrl: img('cards/l_ouragan_fullart.jpg'), isAvailable: true, canBeFullArt: true, playerId: '3', rarityId: '2', expansionId: '1',
        teams: [{ teamId: '2', teamOrder: 1 }], techniquesIds: ['3'],
      },
      {
        id: '106', title: 'La Brute', general: 84, strike: 90, attack: 75, defense: 83, speed: 71, physical: 95, agility: 78,
        imageUrl: img('cards/la_brute_fullart.jpg'), isAvailable: true, canBeFullArt: true, playerId: '5', rarityId: '4', expansionId: '1',
        teams: [{ teamId: '3', teamOrder: 1 }], techniquesIds: ['1'],
      },
      {
        id: '107', title: 'Le Magicien', general: 85, strike: 80, attack: 92, defense: 74, speed: 86, physical: 75, agility: 93,
        imageUrl: img('cards/le_magicien_fullart.jpg'), isAvailable: true, canBeFullArt: true, playerId: '6', rarityId: '5', expansionId: '2',
        teams: [{ teamId: '2', teamOrder: 1 }], techniquesIds: ['2'],
      },
      {
        id: '108', title: 'Le Mur Humain', general: 80, strike: 60, attack: 68, defense: 95, speed: 66, physical: 97, agility: 68,
        imageUrl: img('cards/le_mur_humain_fullart.jpg'), isAvailable: true, canBeFullArt: false, playerId: '7', rarityId: '3', expansionId: '1',
        teams: [{ teamId: '2', teamOrder: 1 }], techniquesIds: ['2'],
      },
    ];

    const nowMs = Date.parse('2026-12-26T12:00:00Z');
    const iso = (deltaSec) => new Date(nowMs + deltaSec * 1000).toISOString();

    const makeCard = (modelId, opts = {}) => ({
      modelId,
      isFoil: Boolean(opts.foil),
      isPrismatic: Boolean(opts.prism),
      isFullArt: Boolean(opts.fullArt),
      isUpgraded: Boolean(opts.up),
      isMaxed: Boolean(opts.max),
    });

    const baseAds = [
      // 1: Single Auction (other's, blue)
      {
        id: '1', version: '2', type: 'AUCTION', state: 'ACTIVE', beginAt: iso(-600), endAt: iso(2700), decisionAt: null,
        isMine: false, isFavorite: false, canFavorite: true, ineligibleByHistory: false, displayPrice: '12500',
        hasWishes: false, cardCount: 1, previewCards: [makeCard('102', { fullArt: true, foil: true, max: true, up: true })],
        sellerActionRequired: false, participantAlertKeys: [],
        _owner: 'acct-beta', _participants: ['acct-alpha'],
      },
      // 2: 16-card Trade lot (+13, purple) with wishes (qty 2 and qty 1)
      {
        id: '2', version: '3', type: 'TRADE', state: 'ACTIVE', beginAt: iso(-300), endAt: iso(3600), decisionAt: null,
        isMine: false, isFavorite: true, canFavorite: true, ineligibleByHistory: false,
        hasWishes: true,
        wishes: [
          { modelId: '107', quantity: '2', isFoil: true, isPrismatic: false, isFullArt: true, isUpgraded: false, isMaxed: true },
          { modelId: '105', quantity: '1', isFoil: false, isPrismatic: true, isFullArt: false, isUpgraded: true, isMaxed: false },
        ],
        cardCount: 16,
        previewCards: [
          makeCard('101', { fullArt: true, foil: true, max: true, up: true }),
          makeCard('107', { foil: true, prism: true, up: true }),
          makeCard('102', { prism: true }),
        ],
        sellerActionRequired: false, participantAlertKeys: ['ad:2:offer:50:VALIDATED'],
        _owner: 'acct-beta', _participants: ['acct-alpha'],
      },
      // 3: Personal Trade ad (yellow!) with seller diode ON (high contrast dark outline!)
      {
        id: '3', version: '4', type: 'TRADE', state: 'ACTIVE', beginAt: iso(-500), endAt: iso(4200), decisionAt: null,
        isMine: true, isFavorite: false, canFavorite: false, ineligibleByHistory: false,
        hasWishes: true,
        wishes: [{ modelId: '102', quantity: '1', isFoil: true, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false }],
        cardCount: 4,
        previewCards: [
          makeCard('106', { fullArt: true, up: true }),
          makeCard('103', { foil: true }),
          makeCard('108', { prism: true }),
        ],
        sellerActionRequired: true, participantAlertKeys: [],
        _owner: 'acct-alpha', _participants: [],
      },
      // 4: Grayed-out ineligible Auction (other's, history incompatibility)
      {
        id: '4', version: '1', type: 'AUCTION', state: 'ACTIVE', beginAt: iso(-120), endAt: iso(5100), decisionAt: null,
        isMine: false, isFavorite: false, canFavorite: true, ineligibleByHistory: true, displayPrice: '4800',
        hasWishes: false, cardCount: 1, previewCards: [makeCard('101', { foil: true, up: true })],
        sellerActionRequired: false, participantAlertKeys: [],
        _owner: 'acct-gamma', _participants: [],
      },
      // 5: Single Trade (1 card, purple, same dimensions as single Auction!)
      {
        id: '5', version: '1', type: 'TRADE', state: 'ACTIVE', beginAt: iso(-60), endAt: iso(5800), decisionAt: null,
        isMine: false, isFavorite: false, canFavorite: true, ineligibleByHistory: false,
        hasWishes: false, cardCount: 1, previewCards: [makeCard('107', { fullArt: true, prism: true })],
        sellerActionRequired: false, participantAlertKeys: [],
        _owner: 'acct-beta', _participants: [],
      },
      // 6: 2-card Trade lot (no +x badge!)
      {
        id: '6', version: '1', type: 'TRADE', state: 'ACTIVE', beginAt: iso(-30), endAt: iso(6400), decisionAt: null,
        isMine: false, isFavorite: false, canFavorite: true, ineligibleByHistory: false,
        hasWishes: false, cardCount: 2,
        previewCards: [makeCard('106', { foil: true }), makeCard('104', { prism: true, up: true })],
        sellerActionRequired: false, participantAlertKeys: [],
        _owner: 'acct-gamma', _participants: [],
      },
      // 7: 3-card Trade lot (no +x badge!) + outbid auction 8 for MY_OFFERS diode test
      {
        id: '7', version: '1', type: 'TRADE', state: 'ACTIVE', beginAt: iso(-20), endAt: iso(7200), decisionAt: null,
        isMine: false, isFavorite: true, canFavorite: true, ineligibleByHistory: false,
        hasWishes: false, cardCount: 3,
        previewCards: [makeCard('101', { fullArt: true }), makeCard('102', { foil: true }), makeCard('108', {})],
        sellerActionRequired: false, participantAlertKeys: [],
        _owner: 'acct-beta', _participants: [],
      },
      // 8: Auction where acct-alpha was outbid -> unread diode in MY_OFFERS!
      {
        id: '8', version: '3', type: 'AUCTION', state: 'ACTIVE', beginAt: iso(-900), endAt: iso(1900), decisionAt: null,
        isMine: false, isFavorite: true, canFavorite: true, ineligibleByHistory: false, displayPrice: '9007199254740995',
        hasWishes: false, cardCount: 1, previewCards: [makeCard('101', { fullArt: true, prism: true, max: true, up: true })],
        sellerActionRequired: false, participantAlertKeys: ['ad:8:outbid:9007199254740993'],
        _owner: 'acct-gamma', _participants: ['acct-alpha'],
      },
    ];

    // Add 28 more ads so we have 36 ads total = 2+ pages at limit=24 (actually let's paginate 12 per page for fast 3-page scroll verification!)
    for (let i = 9; i <= 36; i++) {
      const isAuc = i % 2 === 1;
      baseAds.push({
        id: String(i),
        version: '1',
        type: isAuc ? 'AUCTION' : 'TRADE',
        state: i > 32 ? 'SCHEDULED' : 'ACTIVE',
        beginAt: i > 32 ? iso(600 + i * 30) : iso(-100),
        endAt: iso(7500 + i * 120),
        decisionAt: null,
        isMine: i === 12,
        isFavorite: false,
        canFavorite: i !== 12,
        ineligibleByHistory: false,
        displayPrice: isAuc ? String(1000 + i * 250) : null,
        hasWishes: false,
        cardCount: isAuc ? 1 : 2,
        previewCards: isAuc
          ? [makeCard(catalogModels[i % catalogModels.length].id, { foil: i % 3 === 0 })]
          : [makeCard(catalogModels[i % catalogModels.length].id, { foil: true }), makeCard('108', {})],
        sellerActionRequired: false,
        participantAlertKeys: [],
        _owner: i === 12 ? 'acct-alpha' : 'acct-beta',
        _participants: [],
      });
    }

    const state = {
      serverTime: new Date(nowMs).toISOString(),
      forceErrorOnce: false,
      revokedAdIds: new Set(),
      pendingNoticeForAlpha: true,
      outbidKeyForAd8: 'ad:8:outbid:9007199254740993',
      ad8Version: '3',
      ad8DecisionMode: false,
      calls: [],
      ads: baseAds,
    };
    window.__marketState = state;

    function lotCards(ad) {
      const id = ad.id;
        const fullCards =
          id === '2'
            ? [
                ...ad.previewCards.map((c, idx) => ({
                  ...c,
                  matchesPlayed: String(5 + idx),
                  techniques: [{ techniqueId: '1', masteryLevel: 3, masteryProgress: 0 }],
                })),
                ...Array.from({ length: 12 }, (_, k) => ({
                  modelId: ['101', '102', '103', '105', '106', '108'][k % 6],
                  matchesPlayed: String(k + 1),
                  isFoil: k % 2 === 0,
                  isPrismatic: false,
                  isFullArt: false,
                  isUpgraded: k % 3 === 0,
                  isMaxed: false,
                  techniques: [{ techniqueId: '2', masteryLevel: 1, masteryProgress: 2 }],
                })),
                {
                  modelId: '104', // 16th card (hidden in 3-card fan!)
                  matchesPlayed: '42',
                  isFoil: true,
                  isPrismatic: true,
                  isFullArt: false,
                  isUpgraded: true,
                  isMaxed: true,
                  techniques: [{ techniqueId: '2', masteryLevel: 3, masteryProgress: 0 }],
                },
              ]
            : ad.previewCards.map((c) => ({
                ...c,
                matchesPlayed: '4',
                techniques: [{ techniqueId: '1', masteryLevel: 1, masteryProgress: 3 }],
              }));

      return fullCards;
    }

    function getActor() {
      const store = window.__authStoreRef;
      return store?.user?.id ?? 'acct-alpha';
    }

    function stripPrivate(ad) {
      const { _owner, _participants, ...pub } = ad;
      return structuredClone(pub);
    }

    window.__marketApi = async (endpoint, options = {}) => {
      if (window.localMarket && (endpoint.startsWith('/inazuma/market/') || endpoint === '/inazuma/users/me/initialize')) {
        const res = await window.localMarket(endpoint, { method: options.method, body: options.body });
        if (res && res.__httpError) {
          const { ApiError } = await import('/src/lib/api/api.ts');
          throw new ApiError(res.message, res.status, res.code);
        }
        return res;
      }
      if (endpoint === '/inazuma/users/me/initialize') {
        const actor = getActor();
        return {
          userId: actor,
          gold: actor === 'acct-alpha' ? '18014398509481992' : '50000',
          lockedGold: actor === 'acct-alpha' ? '9007199254740993' : '10000',
          availableGold: actor === 'acct-alpha' ? '9007199254740999' : '40000',
          token: 0,
          badge: 0,
          createdAt: state.serverTime,
          created: false,
        };
      }
      state.calls.push({ endpoint, method: options.method || 'GET', body: options.body || null });
      const actor = getActor();

      // Reference endpoints
      if (endpoint === '/inazuma/players') {
        return [
          { id: 2, nickname: 'Capitaine', description: 'Gardien emblématique de Raimon.', endurance: 95, energy: 92, recovery: 90, fight: 5, combativeness: 5, ardor: 5, positionId: 4, secondPositionId: 3, player: { id: 2, name: 'Mark Evans', elementId: 4 }, techniquesIds: [1, 2] },
          { id: 3, nickname: 'Attaquant de Feu', description: 'Buteur légendaire.', endurance: 88, energy: 90, recovery: 85, fight: 5, combativeness: 4, ardor: 5, positionId: 1, secondPositionId: 2, player: { id: 3, name: 'Axel Blaze', elementId: 1 }, techniquesIds: [3] },
          { id: 4, nickname: 'Libéro', description: 'Variante homonyme.', endurance: 84, energy: 82, recovery: 80, fight: 4, combativeness: 4, ardor: 4, positionId: 3, secondPositionId: 2, player: { id: 4, name: 'Mark Evans', elementId: 2 }, techniquesIds: [1] },
          { id: 5, nickname: 'La Brute', description: 'Défenseur redoutable.', endurance: 90, energy: 80, recovery: 78, fight: 5, combativeness: 5, ardor: 3, positionId: 3, secondPositionId: null, player: { id: 5, name: 'Jack Wallside', elementId: 4 }, techniquesIds: [1] },
          { id: 6, nickname: 'Le Magicien', description: 'Meneur tactique.', endurance: 82, energy: 96, recovery: 88, fight: 4, combativeness: 5, ardor: 4, positionId: 2, secondPositionId: 1, player: { id: 6, name: 'Jude Sharp', elementId: 2 }, techniquesIds: [2] },
          { id: 7, nickname: 'Le Mur Humain', description: 'Mur défensif.', endurance: 92, energy: 78, recovery: 82, fight: 4, combativeness: 4, ardor: 3, positionId: 3, secondPositionId: null, player: { id: 7, name: 'Jim Wraith', elementId: 3 }, techniquesIds: [2] },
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
          { id: 2, name: 'Raimon', logo: img('teams/raimon.png') },
          { id: 3, name: 'Royal Academy', logo: img('teams/royal-academy.png') },
        ];
      }
      if (endpoint === '/inazuma/techniques') {
        return [
          { id: 1, name: 'Main Céleste', power: 85, typeId: 4, elementId: 4, masteryId: 1, learningTokenCost: 10 },
          { id: 2, name: 'Main Magique', power: 98, typeId: 4, elementId: 4, masteryId: 1, learningTokenCost: 15 },
          { id: 3, name: 'Tornade de Feu', power: 94, typeId: 1, elementId: 1, masteryId: 1, learningTokenCost: 12 },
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
        return catalogModels.map((m) => ({
          ...m,
          id: Number(m.id),
          playerId: Number(m.playerId),
          rarityId: m.rarityId == null ? null : Number(m.rarityId),
          teams: m.teams.map((t) => ({ teamId: Number(t.teamId), teamOrder: t.teamOrder })),
          techniquesIds: m.techniquesIds.map(Number),
          isObtained: m.id === '101',
        }));
      }
      if (endpoint.startsWith('/inazuma/boosters')) {
        return [
          { id: 1, group: { isOnHome: true }, family: { imageUrl: img('boosters/booster_raimon.png') } },
          { id: 2, group: { isOnHome: true }, family: { imageUrl: img('boosters/booster_royal.png') } },
        ];
      }
      if (endpoint.includes('/appearances') || endpoint.includes('/recent')) {
        return [];
      }

      // Market endpoints
      if (endpoint === '/inazuma/market/balance') {
        return actor === 'acct-alpha'
          ? { gold: '18014398509481992', lockedGold: '9007199254740993', availableGold: '9007199254740999', serverTime: state.serverTime }
          : { gold: '50000', lockedGold: '10000', availableGold: '40000', serverTime: state.serverTime };
      }

      if (endpoint === '/inazuma/market/catalog') {
        return {
          models: catalogModels,
          expansions: [
            { id: '1', name: 'Raimon' },
            { id: '2', name: 'Chrono' },
            { id: '3', name: 'Galaxy' },
          ],
          ownedModelIds: actor === 'acct-alpha' ? ['101', '106'] : ['102'],
        };
      }

      if (endpoint === '/inazuma/market/alerts') {
        if (actor !== 'acct-alpha') {
          return { serverTime: state.serverTime, sellerAdIds: [], participantEvents: [], hasPendingNotices: false };
        }
        const events = [];
        if (!state.revokedAdIds.has('2')) {
          events.push({ adId: '2', keys: ['ad:2:offer:50:VALIDATED'] });
        }
        if (!state.revokedAdIds.has('8')) {
          const keys = state.ad8DecisionMode ? ['ad:8:decision'] : [state.outbidKeyForAd8];
          events.push({ adId: '8', keys });
        }
        return {
          serverTime: state.serverTime,
          sellerAdIds: state.revokedAdIds.has('3') ? [] : ['3'],
          participantEvents: events,
          hasPendingNotices: state.pendingNoticeForAlpha,
        };
      }

      if (endpoint === '/inazuma/market/operations') {
        return { operationId: '01950000-0000-8000-8000-' + String(Math.floor(Math.random() * 1e12)).padStart(12, '0'), serverTime: state.serverTime };
      }

      const favMatch = /^\/inazuma\/market\/ads\/(\d+)\/favorite$/.exec(endpoint);
      if (favMatch) {
        const adId = favMatch[1];
        if (state.revokedAdIds.has(adId)) {
          const err = new Error('Introuvable');
          err.status = 404;
          err.code = 'missing_ad';
          throw err;
        }
        const body = JSON.parse(options.body);
        const ad = state.ads.find((a) => a.id === adId);
        if (ad) ad.isFavorite = Boolean(body.favorite);
        return { ok: true };
      }

      if (endpoint.startsWith('/inazuma/market/ads?')) {
        if (state.forceErrorOnce) {
          state.forceErrorOnce = false;
          throw new Error('Erreur réseau temporaire');
        }
        const qs = new URLSearchParams(endpoint.split('?')[1]);
        const tab = qs.get('tab') || 'MARKET';
        const sort = qs.get('sort') || 'TIME_ASC';
        const cursor = qs.get('cursor');
        const pageSize = 12; // 36 ads => 3 distinct pages for infinite scroll verification
        let filtered = state.ads.filter((a) => !state.revokedAdIds.has(a.id));

        const model = qs.get('modelId');
        const foil = qs.get('isFoil') === 'true';
        const belongs = {
          MY_ADS: a => a._owner === actor,
          MY_OFFERS: a => a._participants.includes(actor),
          FAVORITES: a => a.isFavorite && a._owner !== actor,
          MARKET: a => a.state !== 'AWAITING_DECISION' && !(a.id === '8' && state.ad8DecisionMode)
            && (!qs.get('type') || a.type === qs.get('type'))
            && lotCards(a).some(c => (!model || c.modelId === model) && (!foil || c.isFoil)),
        };
        const ids = qs.get('ids')?.split(',');
        filtered = filtered.filter(a => ids ? ids.includes(a.id) : belongs[tab](a));

        if (sort === 'PRICE_DESC') {
          filtered = [...filtered].sort((a, b) => {
            if (!a.displayPrice && !b.displayPrice) return Number(b.id) - Number(a.id);
            if (!a.displayPrice) return 1;
            if (!b.displayPrice) return -1;
            return BigInt(b.displayPrice) > BigInt(a.displayPrice) ? 1 : -1;
          });
        } else if (sort === 'LOT_DESC') {
          filtered = [...filtered].sort((a, b) => b.cardCount - a.cardCount || Number(b.id) - Number(a.id));
        }

        const offset = cursor ? Number(cursor.replace('p:', '')) : 0;
        const slice = filtered.slice(offset, offset + (ids ? 60 : pageSize)).map((a) => {
          const pub = stripPrivate(a);
          if (a.id === '8') {
            pub.version = state.ad8Version;
            pub.state = state.ad8DecisionMode ? 'AWAITING_DECISION' : 'ACTIVE';
            pub.decisionAt = state.ad8DecisionMode ? iso(3600) : null;
            pub.participantAlertKeys = actor === 'acct-alpha' ? (state.ad8DecisionMode ? ['ad:8:decision'] : [state.outbidKeyForAd8]) : [];
          }
          if (actor !== 'acct-alpha') {
            pub.isMine = a._owner === actor;
            pub.canFavorite = !pub.isMine;
            pub.sellerActionRequired = false;
            pub.participantAlertKeys = [];
          }
          return pub;
        });
        if (ids) return {
          items: slice, serverTime: state.serverTime,
          members: Object.fromEntries(Object.entries(belongs).map(([name, match]) =>
            [name, filtered.filter(match).map(a => a.id)])),
        };
        const nextOffset = offset + slice.length;
        return {
          serverTime: state.serverTime,
          tab,
          sort,
          items: slice,
          nextCursor: nextOffset < filtered.length ? `p:${nextOffset}` : null,
          reconstructed: false,
        };
      }

      const aucMatch = /^\/inazuma\/market\/auctions\/(\d+)$/.exec(endpoint);
      if (aucMatch) {
        const id = aucMatch[1];
        if (state.revokedAdIds.has(id)) {
          const { ApiError } = await import('/src/lib/api/api.ts');
          throw new ApiError('Opération indisponible', 404, 'missing_ad');
        }
        const ad = state.ads.find((a) => a.id === id) || state.ads[0];
        const isAd8 = id === '8';
        return {
          id,
          version: isAd8 ? state.ad8Version : ad.version,
          state: isAd8 && state.ad8DecisionMode ? 'AWAITING_DECISION' : ad.state,
          serverTime: state.serverTime,
          beginAt: ad.beginAt,
          endAt: ad.endAt,
          decisionAt: isAd8 && state.ad8DecisionMode ? iso(3600) : undefined,
          card: {
            modelId: ad.previewCards[0].modelId,
            matchesPlayed: '12',
            isFoil: ad.previewCards[0].isFoil,
            isPrismatic: ad.previewCards[0].isPrismatic,
            isFullArt: ad.previewCards[0].isFullArt,
            isUpgraded: ad.previewCards[0].isUpgraded,
            isMaxed: ad.previewCards[0].isMaxed,
            techniques: [
              { techniqueId: '1', masteryLevel: 2, masteryProgress: 3 },
              { techniqueId: '2', masteryLevel: 1, masteryProgress: 4 },
            ],
          },
          favoriteCount: '7',
          isFavorite: ad.isFavorite,
          isMine: ad._owner === actor,
          isLeading: isAd8 && state.ad8DecisionMode,
          startingPrice: '5000',
          currentPrice: ad.displayPrice || '12500',
          minimum: '13125',
          step: '5',
          reserveReached: !isAd8,
          canBid: !ad.ineligibleByHistory && !(isAd8 && state.ad8DecisionMode),
          canCancel: ad._owner === actor,
          canDecide: false,
          sellerName: id === '4' ? undefined : 'CoachBeta', // Ad 4 anonymous -> omit sellerName!
          bids: isAd8
            ? [
                { amount: '9007199254740995', createdAt: iso(-120), isMine: false, username: 'RivalGamma' },
                { amount: state.outbidKeyForAd8.split(':').at(-1), createdAt: iso(-240), isMine: true },
              ]
            : [
                { amount: '12500', createdAt: iso(-90), isMine: false, username: 'RivalGamma' },
                { amount: '11000', createdAt: iso(-300), isMine: true, username: 'Alpha' },
              ],
        };
      }

      const trdMatch = /^\/inazuma\/market\/trades\/(\d+)$/.exec(endpoint);
      if (trdMatch) {
        const id = trdMatch[1];
        if (state.revokedAdIds.has(id)) {
          const { ApiError } = await import('/src/lib/api/api.ts');
          throw new ApiError('Opération indisponible', 404, 'missing_ad');
        }
        const ad = state.ads.find((a) => a.id === id) || state.ads[1];
        // Build full 16 cards for ad 2 so card #16 (model 104, null rarity) is inspectable!
        const fullCards = lotCards(ad);
        return {
          id,
          version: ad.version,
          state: ad.state,
          decisionAt: ad.decisionAt,
          serverTime: state.serverTime,
          beginAt: ad.beginAt,
          endAt: ad.endAt,
          isMine: ad._owner === actor,
          isParticipating: id === '2',
          favoriteCount: '4',
          isFavorite: ad.isFavorite,
          sellerName: id === '3' ? 'Alpha' : 'CoachBeta',
          canOffer: ad._owner !== actor,
          canCancel: ad._owner === actor,
          canEditWishes: ad._owner === actor,
          cards: fullCards,
          wishes: ad.wishes || [],
          offers:
            id === '2'
              ? [
                  {
                    id: '50', version: '2', state: 'VALIDATED', createdAt: iso(-200), updatedAt: iso(-100),
                    isMine: true, myAnonymous: true, canEdit: false, canWithdraw: true, canValidate: false, canAccept: false, canReject: false,
                    cards: [{ modelId: '106', matchesPlayed: '3', isFoil: true, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false, techniques: [] }],
                  },
                ]
              : id === '3'
                ? [
                    {
                      id: '60', version: '1', state: 'PENDING', createdAt: iso(-150), updatedAt: iso(-150),
                      isMine: false, username: undefined, // anonymous offer -> no username!
                      canEdit: false, canWithdraw: false, canValidate: true, canAccept: true, canReject: true,
                      cards: [{ modelId: '102', matchesPlayed: '2', isFoil: true, isPrismatic: false, isFullArt: true, isUpgraded: false, isMaxed: false, techniques: [] }],
                    },
                  ]
                : [],
        };
      }

      throw new Error('Unhandled endpoint: ' + endpoint);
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
      ],
    });
    const pinia = createPinia();
    const app = createApp({ render: () => h(RouterView) });
    app.use(pinia);
    app.use(router);
    window.__router = router;
    window.__authStoreRef = useAuthStore(pinia);
    window.__marketStoreRef = useMarketStore(pinia);
    await router.push(startRoute);
    app.mount('#app');
  }, { startRoute: initialRoute, initialUserId: tokenASub || null });
  }

  await page.goto('http://127.0.0.1:5491/market-fixture.html');
  await mountMarketApp(page, '/inazuma/home');

  if (port) {
    await page.click('[data-testid="home-market-button"]');
    await page.locator('[data-ad-id="1"]').click();
    await page.waitForSelector('[data-testid="auction-detail-content"]');
    await page.evaluate(() => window.__marketStoreRef.syncMarket());
    assert.equal(await page.evaluate(() => window.__marketStoreRef.openDetail.data.id), '1');
    assert.equal(await page.locator('[data-ad-id="1"]').count(), 1);
    assert.ok(integrationCalls.some((c) => c.endpoint.includes('&ids=1')));
    assert.ok(integrationCalls.filter((c) => c.endpoint.endsWith('/auctions/1')).length >= 2);
    await capture('15-ktor.png', { viewport: '1440x900', simulated: false, api: 'Ktor / PostgreSQL, session locale, référentiels simulés' });
    await page.click('[data-testid="close-detail"]');
    page.setDefaultTimeout(6000);

    const button = (name) => page.getByRole('button', { name, exact: true });
    const shot = async (name, extra = {}) =>
      capture('P-' + name + '.png', {
        state: name,
        viewport: page.viewportSize(),
        simulated: false,
        api: 'Ktor + PostgreSQL, session et référentiels simulés',
        ...extra,
      });
    const tab = async (id) => {
      await page.click('[data-testid="tab-' + id + '"]');
      await waitTabSettled(id);
    };
    const card = async () => {
      await button('＋ Carte').click();
      await page.locator('dialog[open] .grid button').first().click();
      await page.locator('dialog[open] tr').first().waitFor();
    };

    // R2 integrated: enter PUBLISH, verify hidden MARKET anchor/scroll is preserved when clicking real Actualiser button!
    await tab('PUBLISH');
    await page.evaluate(() => {
      window.__marketStoreRef.saveScrollAnchor('MARKET', { anchorId: '1', anchorOffset: 118, anchorNeighbors: ['2'], scrollY: 180 });
    });
    await shot('choix');
    const callsBeforeRefresh = integrationCalls.length;
    await page.click('[data-testid="market-refresh"]');
    await page.waitForTimeout(250);
    const refreshEndpoints = integrationCalls.slice(callsBeforeRefresh).map((c) => c.endpoint);
    assert.ok(refreshEndpoints.some((e) => e.endsWith('/inventory')), `Actualiser doit lire inventory: ${refreshEndpoints}`);
    assert.ok(refreshEndpoints.some((e) => e.endsWith('/operations')), `Actualiser doit lire operations: ${refreshEndpoints}`);
    assert.ok(!refreshEndpoints.some((e) => e.includes('/ads?tab=MARKET')), `Actualiser ne doit pas réinitialiser MARKET: ${refreshEndpoints}`);
    const preservedMarket = await page.evaluate(() => {
      const m = window.__marketStoreRef.tabMemory.MARKET;
      return { ids: m.slots.map((s) => s.id), anchorId: m.anchorId, scrollY: m.scrollY };
    });
    assert.deepEqual(preservedMarket.ids, ['1', '2']);
    assert.equal(preservedMarket.anchorId, '1');
    assert.equal(preservedMarket.scrollY, 180);

    // P01, P02, P04, P08 pre-confirmation zero side-effects
    await button('Enchère').click();
    await card();
    await page.locator('dialog[open] tr').last().scrollIntoViewIfNeeded();
    await shot('motifs');
    await page.locator('dialog[open] tr').first().click();
    await page.getByLabel('Prix de départ').fill('9007199254740993');
    await page.getByLabel('Prix de réserve', { exact: true }).fill('9223372036854775807');
    await page.getByLabel('Publier anonymement').check();
    await shot('prix');
    await button('Publier').click();
    await button('Annuler').click();
    // Prove P08 pre-confirmation: 0 ads created, 0 newly locked cards, d's PENDING offer on ad 2 intact!
    const preConfirmCheck = await page.evaluate(async () => {
      const myAds = await window.localMarket('/inazuma/market/ads?tab=MY_ADS', {});
      const inv = await window.localMarket('/inazuma/market/inventory', {});
      const trade2 = await window.localMarket('/inazuma/market/trades/2', {});
      return {
        myAdsCount: myAds.items.length,
        lockedCount: inv.cards.filter((c) => c.locked).length,
        pendingOfferCount: trade2.offers.filter((o) => o.isMine && o.state === 'PENDING').length,
      };
    });
    assert.deepEqual(preConfirmCheck, { myAdsCount: 0, lockedCount: 1, pendingOfferCount: 1 });

    // P08 draft persistence + P12/R3 lost response + REAL document reload + exact replay (Ad 3)
    await button('Publier').click();
    await shot('confirmation-3');
    await button('Confirmer').evaluate((el) => {
      el.click();
      el.click();
    });
    await button('Reprendre le même envoi').waitFor();
    const postsBeforeReload = integrationCalls.filter((c) => c.method === 'POST' && c.endpoint.endsWith('/auctions')).length;
    assert.equal(postsBeforeReload, 1);

    // REAL document reload! sessionStorage survives, ZERO automatic POST on mount!
    await page.reload();
    await mountMarketApp(page, '/inazuma/market');
    await tab('PUBLISH');
    await button('Reprendre le même envoi').waitFor();
    assert.equal(
      integrationCalls.filter((c) => c.method === 'POST' && c.endpoint.endsWith('/auctions')).length,
      1,
      'Aucun renvoi automatique après rechargement réel',
    );
    await shot('reprise-rechargement');
    await button('Reprendre le même envoi').click();
    await page.locator('[data-ad-id="3"]').waitFor();
    await waitTabSettled('MY_ADS');
    await shot('annonces-3');

    // Load MARKET (now containing 3, 1, 2) BEFORE publishing Ad 4 so R1 tests genuine discovery of a newly created ad!
    await tab('MARKET');
    await page.locator('[data-ad-id="3"]').waitFor();
    assert.equal(await page.locator('[data-ad-id="3"]').count(), 1, 'Aucun doublon sur MARKET');

    // P04 equal prices with autoReject=false + R1 integrated return to MARKET + P15 reserve reached by second account b during cancellation dialog (Ad 4)!
    await tab('PUBLISH');
    await button('Enchère').click();
    assert.equal(await page.getByLabel('Prix de départ').inputValue(), '');
    await card();
    await page.locator('dialog[open] tr[aria-disabled=false]').first().click();
    await page.getByLabel('Prix de départ').fill('100');
    await page.getByLabel('Prix de réserve', { exact: true }).fill('100');
    const autoRejectBox = page.getByLabel("Refuser automatiquement la vente si le prix de réserve n'est pas atteint");
    assert.equal(await autoRejectBox.isChecked(), true);
    await autoRejectBox.uncheck();
    assert.equal(await autoRejectBox.isChecked(), false);
    await button('Publier').click();
    await button('Confirmer').click();
    await page.locator('[data-ad-id="4"]').waitFor();
    await waitTabSettled('MY_ADS');

    // R1 integrated: return to MARKET (which was loaded BEFORE Ad 4 existed) -> discreet pending refresh banner, then apply on demand!
    await tab('MARKET');
    await page.waitForSelector('[data-testid="market-pending-refresh"]');
    await shot('retour-public');
    await page.click('[data-testid="market-pending-refresh"] button');
    await page.locator('[data-ad-id="4"]').waitFor();
    assert.equal(await page.locator('[data-testid="market-pending-refresh"]').count(), 0);
    assert.equal(await page.locator('[data-ad-id="4"]').count(), 1, 'Aucun doublon après actualisation');
    // Negative control in search selector: unavailable model 103 (Homonyme Libero) excluded; available null-rarity model 104 included
    await page.locator('#market-model-search').click();
    await page.locator('#market-model-search').fill('Homonyme Libero');
    await page.locator('ul[role="listbox"]').waitFor({ state: 'visible' });
    assert.equal(await page.locator('ul[role="listbox"] button').count(), 0, 'Modèle indisponible 103 exclu de la recherche marché');
    assert.ok((await page.locator('ul[role="listbox"]').innerText()).includes('Aucun modèle trouvé dans le catalogue.'));
    await page.locator('#market-model-search').fill('Modele Sans Rarete');
    await page.locator('ul[role="listbox"] button', { hasText: 'Modele Sans Rarete' }).waitFor({ state: 'visible' });
    assert.ok((await page.locator('ul[role="listbox"]').innerText()).includes('Sans rareté'));
    await page.locator('#market-model-search').fill('');
    await page.keyboard.press('Escape');
    await tab('MY_ADS');

    // Open Ad 4 detail, open cancel dialog (check certain cooldown "72 h" and NO "peut s’appliquer"),
    // then have second account b place bid=100 reaching reserve while dialog stays open!
    await page.locator('[data-ad-id="4"]').click();
    await page.waitForSelector('[data-testid="auction-detail-content"]');
    await button('Annuler l’annonce').click();
    const cancelText = await page.locator('dialog[open]').innerText();
    assert.ok(cancelText.includes('72 h'), `Délai certain attendu: ${cancelText}`);
    assert.ok(!cancelText.includes('peut s’appliquer') && !cancelText.includes("peut s'appliquer"));
    await shot('annulation-delai');
    await page.evaluate(async () => {
      const op = await window.localMarketSecondAccount('/inazuma/market/operations', { method: 'POST', body: '{}' });
      await window.localMarketSecondAccount('/inazuma/market/auctions/4/bids', {
        method: 'POST',
        body: JSON.stringify({ operationId: op.operationId, version: '1', amount: '100', anonymous: false }),
      });
    });
    await button('Confirmer').click();
    await page.waitForSelector('[data-testid="seller-alert"]');
    await page.waitForFunction(() => !document.querySelector('dialog[open]'));
    assert.equal(await button('Annuler l’annonce').count(), 0, 'Le bouton Annuler doit disparaître après réserve atteinte');
    await shot('conflit-reserve');
    await page.click('[data-testid="close-detail"]');

    // Mobile 375x812: 16-card trade + all 3 cosmetics + hidden Full Art + UP+MAX double badge + qty 2 & qty 1 + schedule (Ad 5)
    await page.setViewportSize({ width: 375, height: 812 });
    await tab('PUBLISH');
    await button('Échange').click();
    assert.equal(await page.getByLabel('Publier anonymement').isChecked(), true);
    await card();
    for (let i = 0; i < 16; i++) {
      await page.locator('dialog[open] tr[aria-disabled=false][aria-selected=false]').first().click();
    }
    assert.equal(await page.locator('dialog[open] tr[aria-disabled=false][aria-selected=false]').count(), 0);
    await page.locator('dialog[open] tr[aria-selected=true]').first().click();
    await page.locator('dialog[open] tr[aria-disabled=false][aria-selected=false]').first().click();
    await page.getByText('Terminer · 16/16').click();
    await capture('P-lot.png', { fullPage: true, viewport: page.viewportSize(), state: 'Lot de 16 complet', simulated: false, api: 'Ktor + PostgreSQL, session et référentiels simulés' });
    await button('Publier').scrollIntoViewIfNeeded();
    await shot('lot-pied', { state: 'Bas du lot de 16 et pied de formulaire à taille lisible' });

    // Wish 1: model 101 (canBeFullArt=true) with all 3 cosmetics + UP+MAX double badge + qty 2
    await button('Ajouter un souhait').click();
    await page.locator('dialog[open] .grid button').filter({ hasText: 'Gardien Legendaire' }).first().click();
    await page.locator('dialog[open] button', { hasText: 'Foil' }).click();
    await page.locator('dialog[open] button', { hasText: 'Prismatique' }).click();
    await page.locator('dialog[open] button', { hasText: 'Full Art' }).click();
    await page.locator('dialog[open] button').filter({ hasText: 'UP' }).click();
    await page.locator('dialog[open] button').filter({ hasText: 'MAX' }).click();
    await page.locator('dialog[open] button', { hasText: '+' }).click();
    assert.equal(await page.getByText('Erreur données').count(), 0);
    await shot('badges');
    // Active click on UP clears BOTH UP and MAX without touching cosmetics or quantity!
    await page.locator('dialog[open] button').filter({ hasText: 'UP' }).click();
    assert.equal(await page.locator('dialog[open] button[aria-pressed=true]').count(), 3, 'Les 3 cosmétiques restent actifs');
    assert.equal((await page.locator('[data-testid="wish-quantity"]').innerText()).trim(), '2');
    await page.locator('dialog[open] button').filter({ hasText: 'MAX' }).click();
    await button('Valider').click();

    // Wish 2: model 104 (available, rarity NULL, canBeFullArt=false) -> Full Art button hidden, qty 1
    // Negative control in wish selector: unavailable model 103 (Homonyme Libero) must remain excluded
    await button('Ajouter un souhait').click();
    await page.locator('dialog[open] .grid button').first().waitFor({ state: 'visible' });
    assert.equal(await page.locator('dialog[open] .grid button').filter({ hasText: 'Homonyme Libero' }).count(), 0, 'Modèle indisponible 103 exclu du sélecteur de souhaits');
    await page.locator('dialog[open] .grid button').filter({ hasText: 'Modele Sans Rarete' }).first().click();
    assert.equal(await page.locator('dialog[open] button', { hasText: 'Full Art' }).count(), 0, 'Full Art masqué si indisponible');
    await button('Valider').click();

    // Schedule + automatic reduction from 24:00
    await page.getByLabel('Durée (HH:MM)').fill('24:00');
    await page.getByLabel('Programmer le début').check();
    const date = await page.evaluate(() => {
      const d = new Date(window.__marketStoreRef.serverNowMs + 3600000);
      const p = (n) => String(n).padStart(2, '0');
      return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`;
    });
    await page.locator('input[type=datetime-local]').fill(date);
    assert.equal(await page.getByLabel('Durée (HH:MM)').inputValue(), '23:00', 'Réduction automatique de 24:00 à 23:00');
    await button('Publier').scrollIntoViewIfNeeded();
    await shot('programme');
    await button('Publier').click();
    await shot('confirmation-5');
    await button('Confirmer').click();
    await page.locator('[data-ad-id="5"]').waitFor();
    await waitTabSettled('MY_ADS');
    await shot('annonces-5');

    // P05/P06/P14: verify qty 2 shows x2 and qty 1 omits pill in wishes tooltip, edit wishes & check grid tooltip, then empty wishes
    await page.locator('[data-ad-id="5"]').click();
    await page.waitForSelector('[data-testid="trade-detail-content"]');
    const detailWishesBtn = page.locator('[data-testid="trade-detail-content"] button[aria-label="Voir les souhaits d\'échange"]');
    await detailWishesBtn.click();
    await page.waitForSelector('[data-testid="trade-detail-content"] .wishes-popover');
    const wishPills = await page.locator('[data-testid="trade-detail-content"] .wishes-popover span', { hasText: /^x\d+$/ }).allInnerTexts();
    assert.deepEqual(wishPills, ['x2'], 'Quantité 2 affichée (x2), quantité 1 sans pastille');
    await detailWishesBtn.click();
    await button('Modifier les souhaits').click();
    await page.locator('.seller').scrollIntoViewIfNeeded();
    await shot('edition');
    // Remove qty-1 wish first, save -> verify grid tooltip still exists with x2
    await page.locator('.seller').getByText('×1').click();
    await button('Supprimer').click();
    await button('Enregistrer les souhaits').click();
    await button('Modifier les souhaits').waitFor();
    await page.click('[data-testid="close-detail"]');
    await page.locator('[data-ad-id="5"] button[aria-label="Voir les souhaits d\'échange"]').click();
    await page.waitForSelector('.wishes-popover');
    await shot('souhaits-infobulle');
    await page.locator('[data-ad-id="5"] button[aria-label="Voir les souhaits d\'échange"]').click();

    // Now empty wishes completely -> verify tooltip icon removed on grid!
    await page.locator('[data-ad-id="5"]').click();
    await button('Modifier les souhaits').click();
    await page.locator('.seller').getByText('×2').click();
    await button('Supprimer').click();
    await button('Enregistrer les souhaits').click();
    await button('Modifier les souhaits').waitFor();
    await button('Annuler l’annonce').click();
    await shot('annulation');
    await button('Annuler').click();
    await page.click('[data-testid="close-detail"]');
    assert.equal(await page.locator('[data-ad-id="5"] button[aria-label="Voir les souhaits d\'échange"]').count(), 0);

    // Keyboard & touch quick trade (Ad 6) + cancel confirmed -> purged cleanly without unexpected access-loss notice
    await tab('PUBLISH');
    await button('Échange').focus();
    await page.keyboard.press('Enter');
    await button('＋ Carte').focus();
    await page.keyboard.press('Enter');
    await page.locator('dialog[open] .grid button').first().focus();
    await page.keyboard.press('Enter');
    const firstRow = page.locator('dialog[open] tr[aria-disabled=false]').first();
    await firstRow.waitFor();
    await firstRow.focus();
    await page.keyboard.press('Enter');
    await page.getByText('Terminer · 1/16').tap();
    await button('Publier').tap();
    await button('Confirmer').click();
    await page.locator('[data-ad-id="6"]').waitFor();
    await waitTabSettled('MY_ADS');
    await page.locator('[data-ad-id="6"]').click();
    await button('Annuler l’annonce').click();
    await button('Confirmer').click();
    await page.locator('[data-ad-id="6"]').waitFor({ state: 'detached' });
    assert.equal(await page.locator('[data-testid="market-detail-modal"]').count(), 0);
    assert.equal(await page.locator('[data-testid="market-closed-notice"]').count(), 0, 'Pas d’avis de perte d’accès imprévue sur annulation volontaire');
    assert.deepEqual(pageErrors, []);
    assert.deepEqual(consoleErrors, []);
    writeFileSync(resolve(visualDir, 'ktor.json'), JSON.stringify(visualsIndex, null, 2));
    console.log('Market Ktor browser checks passed');
  } else {
  // --- N01 & N13: Home screen with Market button + yellow diode (without acking notices!) ---
  await page.waitForSelector('[data-testid="home-market-button"]');
  await page.waitForSelector('[data-testid="home-market-diode"]');
  await capture('00-accueil-diode.png', {
    screen: 'Accueil Inazuma TCG',
    viewport: '1440x900',
    state: 'Bouton Marché des transferts avec diode jaune active (avis/alertes sans acquittement)',
    scenarios: ['N01', 'N13'],
    simulated: true,
  });

  // Navigate to Market via Home button
  await page.click('[data-testid="home-market-button"]');
  await page.waitForSelector('[data-testid="market-grid"]');
  await page.waitForSelector('[data-testid="market-balance"]');

  // Verify exact bigint balance > MAX_SAFE_INTEGER
  const balanceText = await page.locator('[data-testid="market-balance"]').innerText();
  assert.equal(balanceText.trim(), '9\u202F007\u202F199\u202F254\u202F740\u202F999 (9\u202F007\u202F199\u202F254\u202F740\u202F993)');

  // Verify 5 tabs, NO counters on tabs, PUBLISH enabled
  assert.equal(await page.locator('[role="tab"]').count(), 5);
  assert.equal(await page.locator('[data-testid="tab-PUBLISH"]').isDisabled(), false);
  assert.equal(await page.locator('[data-testid="tab-diode-MY_ADS"]').isVisible(), true);
  assert.equal(await page.locator('[data-testid="tab-diode-MY_OFFERS"]').isVisible(), true);
  for (const tid of ['MARKET', 'MY_ADS', 'MY_OFFERS', 'FAVORITES']) {
    const label = await page.locator(`[data-testid="tab-${tid}"]`).innerText();
    assert.ok(!/\d/.test(label), `Tab ${tid} must not display a counter: "${label}"`);
  }

  // --- N09: Mixed grid visual capture + strict metadata exclusion + uniform geometry ---
  await page.waitForTimeout(250);
  await capture('01-grille-mixte-1440.png', {
    screen: 'Grille Marché public (mixte)',
    viewport: '1440x900',
    state: 'Enchère bleue, échange lot 16 (+13) violet, annonce personnelle jaune avec diode contrastée, enchère grisée',
    scenarios: ['N01', 'N09'],
    simulated: true,
  });

  // Verify +13 on ad 2, +1 on ad 3, NO +x on ad 6 (2 cards) and ad 7 (3 cards)
  assert.equal((await page.locator('[data-ad-id="2"] [data-testid="hidden-count"]').innerText()).trim(), '+13');
  assert.equal((await page.locator('[data-ad-id="3"] [data-testid="hidden-count"]').innerText()).trim(), '+1');
  assert.equal(await page.locator('[data-ad-id="6"] [data-testid="hidden-count"]').count(), 0);
  assert.equal(await page.locator('[data-ad-id="7"] [data-testid="hidden-count"]').count(), 0);

  // Verify same height between single auction (1) and single trade (5)
  const boxAuc1 = await page.locator('[data-ad-id="1"]').boundingBox();
  const boxTrd5 = await page.locator('[data-ad-id="5"]').boundingBox();
  assert.ok(Math.abs(boxAuc1.height - boxTrd5.height) <= 2, `Height mismatch: ${boxAuc1.height} vs ${boxTrd5.height}`);

  // Verify ZERO excluded visible text inside grid cards (sr-only excluded)
  const visibleGridText = await page.evaluate(() => {
    const clone = document.querySelector('[data-testid="market-grid"]').cloneNode(true);
    clone.querySelectorAll('.sr-only').forEach((n) => n.remove());
    return clone.textContent || '';
  });
  for (const forbidden of ['Enchère', 'Échange', 'CoachBeta', 'RivalGamma', 'réserve', 'Réserve', 'favoris', 'Enchérir', 'Proposer']) {
    assert.ok(!visibleGridText.includes(forbidden), `Forbidden visible text in grid: "${forbidden}"`);
  }

  // --- N10: Wishes tooltip isolated from detail click (click/tap & hover) ---
  await page.locator('[data-ad-id="2"] button[aria-label="Voir les souhaits d\'échange"]').click();
  await page.waitForSelector('.wishes-popover');
  assert.equal(await page.locator('[data-testid="market-detail-modal"]').count(), 0, 'Clicking wishes icon must NOT open detail');
  await capture('06-souhaits-infobulle.png', {
    screen: 'Infobulle des souhaits d’échange',
    viewport: '1440x900',
    state: 'Souhaits affichés avec mini-cartes statiques et pastille x2 (annonce grisée visible à droite)',
    scenarios: ['N09', 'N10'],
    simulated: true,
  });
  // Close wishes tooltip by clicking trigger again
  await page.locator('[data-ad-id="2"] button[aria-label="Voir les souhaits d\'échange"]').click();

  // Isolated favorite toggle on ad 1 must NOT open detail!
  await page.locator('[data-ad-id="1"] [data-testid="favorite-toggle"]').click();
  await page.waitForTimeout(150);
  assert.equal(await page.locator('[data-testid="market-detail-modal"]').count(), 0);
  assert.equal(await page.locator('[data-ad-id="1"] [data-testid="favorite-toggle"]').getAttribute('aria-pressed'), 'true');

  // --- N04 & N05 & N06: Open search & filters panel, verify complete catalog + invalid price bounds ---
  await page.click('[data-testid="toggle-filters"]');
  await page.waitForSelector('[data-testid="filters-panel"]');
  assert.equal(await page.locator('[data-testid="filters-panel"]').getByText('Joueur', { exact: true }).count(), 0);
  await page.fill('#market-model-search', 'Mark Evans');
  await page.waitForSelector('ul[role="listbox"] button');
  assert.match(await page.locator('ul[role="listbox"]').innerText(), /Mark Evans/);
  await page.fill('#market-model-search', 'Homonyme');
  await page.waitForSelector('ul[role="listbox"]');
  assert.equal(await page.locator('ul[role="listbox"] button').count(), 0);
  await page.fill('#market-model-search', 'Sans Rareté');
  await page.waitForSelector('ul[role="listbox"] button');
  const optionText = await page.locator('ul[role="listbox"]').innerText();
  assert.ok(optionText.includes('Meneur Sans Rareté'), 'Null-rarity model must appear in catalog search');
  assert.ok(optionText.includes('Sans rareté'));
  await page.fill('[data-testid="filter-min-price"]', '500');
  await page.fill('[data-testid="filter-max-price"]', '100');
  await page.waitForSelector('[data-testid="price-error"]');
  await capture('02-recherche-filtres-1440.png', {
    screen: 'Recherche catalogue complet et filtres publics ouverts',
    viewport: '1440x900',
    state: 'Recherche modèle sans rareté, panneau filtres cumulables et validation min > max',
    scenarios: ['N04', 'N05', 'N06'],
    simulated: true,
  });
  // Clear invalid price & search, close search listbox, verify price disabled when type=TRADE
  await page.fill('[data-testid="filter-min-price"]', '');
  await page.fill('[data-testid="filter-max-price"]', '');
  await page.fill('#market-model-search', '');
  await page.keyboard.press('Escape');
  await page.locator('[data-testid="filters-panel"] button:has-text("Échanges")').click();
  assert.equal(await page.locator('[data-testid="filter-min-price"]').isDisabled(), true);
  await page.click('[data-testid="reset-filters"]');
  await page.click('[data-testid="toggle-filters"]');

  // --- N10: Read-only Auction detail (including blurred backdrop & direct technique progression) ---
  await page.locator('[data-ad-id="1"]').click();
  await page.waitForSelector('[data-testid="auction-detail-content"]');
  await capture('07-detail-enchere.png', {
    screen: 'Détail lecture seule d’une enchère',
    viewport: '1440x900',
    state: 'Modale centrée sur fond flouté sans panneau coloré, techniques visibles, prix principal et bulles',
    scenarios: ['N10'],
    simulated: true,
  });
  await page.keyboard.press('Escape');
  await page.waitForSelector('[data-testid="market-detail-modal"]', { state: 'detached' });

  // Grayed-out ad 4 MUST still open detail (anonymous -> no sellerName!)
  await page.locator('[data-ad-id="4"]').click();
  await page.waitForSelector('[data-testid="auction-detail-content"]');
  assert.equal(await page.locator('[data-testid="detail-seller-name"]').count(), 0, 'Anonymous auction must omit sellerName');
  await page.click('[data-testid="close-detail"]');

  // --- N10: Read-only Trade 16-card detail + inspect 16th hidden card (model 104, null rarity) ---
  await page.locator('[data-ad-id="2"]').click();
  await page.waitForSelector('[data-testid="trade-detail-content"]');
  assert.equal(await page.locator('[data-testid="trade-detail-lot-grid"] > button').count(), 16);
  await page.mouse.move(2,2);
  await page.waitForTimeout(300);
  await capture('10-echange-haut.png', {viewport:'1440x900',simulated:true});
  // Click the 16th card (index 15 = model 104, null rarity, sorted last!)
  await page.locator('[data-testid="trade-lot-card-15"]').click();
  await page.waitForSelector('[data-testid="inspected-trade-card"]');
  assert.ok((await page.locator('[data-testid="inspected-trade-card"]').innerText()).includes('Meneur Sans Rareté'));
  await page.mouse.move(10, 10);
  await page.locator('[data-testid="inspected-trade-card"]').scrollIntoViewIfNeeded();
  await page.waitForTimeout(200);
  await capture('08-detail-echange-16.png', {
    screen: 'Détail lecture seule d’un échange (lot de 16 cartes)',
    viewport: '1440x900',
    state: '16 cartes affichées, 16e carte masquée (sans rareté) inspectée avec progression de technique',
    scenarios: ['N09', 'N10'],
    simulated: true,
  });
  await page.click('[data-testid="close-detail"]');

  // --- N12 & N13: Personal tabs (MY_ADS diode stays ON after view; MY_OFFERS diode turns OFF after view; FAVORITES) ---
  await page.click('[data-testid="tab-MY_ADS"]');
  await page.waitForSelector('[data-testid="tab-MY_ADS"][aria-selected="true"]');
  await page.waitForSelector('[data-ad-id="3"]');
  await page.waitForTimeout(150);
  assert.equal(await page.locator('#market-model-search').count(), 0, 'Public search must be absent on MY_ADS');
  await capture('03-mes-annonces-diode.png', {
    screen: 'Onglet Mes annonces',
    viewport: '1440x900',
    state: 'Annonce personnelle jaune avec diode active (contraste bordure sombre) et diode sur onglet',
    scenarios: ['N02', 'N12'],
    simulated: true,
  });
  // Viewing own ad MUST NOT turn off seller diode!
  await page.locator('[data-ad-id="3"]').click();
  await page.waitForSelector('[data-testid="trade-detail-content"]');
  await page.click('[data-testid="close-detail"]');
  assert.equal(await page.locator('[data-testid="tab-diode-MY_ADS"]').isVisible(), true, 'Seller diode must remain ON after read');

  await page.click('[data-testid="tab-MY_OFFERS"]');
  await page.waitForSelector('[data-testid="tab-MY_OFFERS"][aria-selected="true"]');
  await page.waitForSelector('[data-ad-id="8"]');
  await page.waitForTimeout(150);
  // Ad 2 was already viewed above (VALIDATED key marked read), ad 8 is STILL unread!
  assert.equal(await page.locator('[data-testid="tab-diode-MY_OFFERS"]').isVisible(), true);
  assert.equal(await page.locator('[data-ad-id="8"] .market-diode').isVisible(), true);
  assert.equal(await page.locator('[data-ad-id="2"] .market-diode').count(), 0, 'Read trade alert diode must be OFF');
  await capture('04-mes-offres-diode.png', {
    screen: 'Onglet Mes offres',
    viewport: '1440x900',
    state: 'Enchère dépassée avec diode jaune active (grand prix exact > 2^53) et échange déjà consulté sans diode',
    scenarios: ['N02', 'N12'],
    simulated: true,
  });

  // View ad 8 detail -> marks outbid key read -> MY_OFFERS diode turns OFF!
  await page.locator('[data-ad-id="8"]').click();
  await page.waitForSelector('[data-testid="auction-detail-content"]');
  await page.click('[data-testid="close-detail"]');
  assert.equal(await page.locator('[data-testid="tab-diode-MY_OFFERS"]').count(), 0, 'All participant alerts read -> diode OFF');

  // Bumping ad 8 version WITHOUT new event MUST NOT re-light diode; a NEW outbid key MUST re-light it!
  await page.evaluate(async () => {
    window.__marketState.ad8Version = '9';
    await window.__marketStoreRef.syncMarket();
  });
  assert.equal(await page.locator('[data-testid="tab-diode-MY_OFFERS"]').count(), 0);
  await page.evaluate(async () => {
    window.__marketState.outbidKeyForAd8 = 'ad:8:outbid:9007199254740994';
    await window.__marketStoreRef.syncMarket();
  });
  assert.equal(await page.locator('[data-testid="tab-diode-MY_OFFERS"]').isVisible(), true, 'New outbid must re-light diode');

  // --- N11: Access kept in AWAITING_DECISION vs Access lost (404 -> close ONCE & purge cache/DOM!) ---
  await page.locator('[data-ad-id="8"]').click();
  await page.waitForSelector('[data-testid="auction-detail-content"]');
  // Authorized leader enters decision -> detail STAYS OPEN and updates in place!
  await page.evaluate(async () => {
    window.__marketState.ad8DecisionMode = true;
    await window.__marketStoreRef.syncMarket();
  });
  assert.equal(await page.locator('[data-testid="market-detail-modal"]').isVisible(), true);
  assert.ok((await page.locator('[data-testid="market-detail-modal"]').innerText()).includes('Décision'));

  // Now lose access (404 missing_ad) -> detail closes ONCE, data purged, neutral slot shown!
  await page.evaluate(async () => {
    window.__marketState.revokedAdIds.add('8');
    await window.__marketStoreRef.syncMarket();
  });
  assert.equal(await page.locator('[data-testid="market-detail-modal"]').count(), 0, 'Detail must close on access loss');
  assert.equal(await page.locator('[data-testid="market-closed-notice"]').isVisible(), true);
  assert.equal(await page.locator('[data-neutral-ad-id="8"]').isVisible(), true);
  const purgedOk = await page.evaluate(() => {
    const slots = window.__marketStoreRef.tabMemory.MY_OFFERS.slots;
    const s = slots.find((x) => x.id === '8');
    return s && s.kind === 'neutral' && !('ad' in s);
  });
  assert.equal(purgedOk, true, 'Purged slot must hold zero ad fields');

  await capture('11-retrait.png',{viewport:'1440x900',simulated:true});
  // FAVORITES tab screenshot
  await page.click('[data-testid="market-closed-notice"] button');
  await page.click('[data-testid="tab-FAVORITES"]');
  await page.waitForSelector('[data-testid="tab-FAVORITES"][aria-selected="true"]');
  await page.waitForSelector('[data-ad-id="2"]');
  await page.waitForTimeout(150);
  await capture('05-favoris.png', {
    screen: 'Onglet Favoris',
    viewport: '1440x900',
    state: 'Annonces suivies encore accessibles, tris seuls sans filtres publics',
    scenarios: ['N02', 'N03'],
    simulated: true,
  });

  // --- N07 & N08: 3-page pagination, scroll & focus restoration (and neighbor fallback!) ---
  await page.click('[data-testid="tab-MARKET"]');
  await page.waitForSelector('[data-testid="market-grid"]');
  // Drive progressive loading across all 3 pages (via IntersectionObserver scroll or fallback Load More button)
  for (let step = 0; step < 5; step++) {
    if (await page.locator('[data-testid="market-end-of-list"]').isVisible()) break;
    if (await page.locator('[data-testid="market-load-more"]').isVisible()) {
      await page.click('[data-testid="market-load-more"]');
    } else {
      await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight));
    }
    await page.waitForTimeout(200);
  }
  await page.waitForSelector('[data-testid="market-end-of-list"]');
  const pagedCalls = await page.evaluate(() =>
    window.__marketState.calls.filter((c) => c.endpoint.includes('tab=MARKET') && c.endpoint.includes('cursor=')).length,
  );
  assert.ok(pagedCalls >= 2, `Expected at least 2 cursor page loads (3 pages total), got ${pagedCalls}`);
  const totalLoaded = await page.locator('[data-ad-id]').count();
  assert.ok(totalLoaded >= 34, `Expected >= 34 ads across 3 pages, got ${totalLoaded}`);

  // Scroll down to ad 30 on page 3, open detail, close -> restore scroll & focus to ad 30!
  const ad30 = page.locator('[data-ad-id="30"]');
  await ad30.scrollIntoViewIfNeeded();
  const scrollBefore = await page.evaluate(() => window.scrollY);
  assert.ok(scrollBefore > 500, `Expected scrolled down on page 3, scrollY=${scrollBefore}`);
  await ad30.click();
  await page.waitForSelector('[data-testid="market-detail-modal"]');
  await page.click('[data-testid="close-detail"]');
  const afterRestore = await page.evaluate(() => ({
    scrollY: window.scrollY,
    focusedAdId: document.activeElement?.getAttribute('data-ad-id'),
  }));
  assert.equal(afterRestore.focusedAdId, '30', 'Focus must return to anchor card 30');
  assert.ok(Math.abs(afterRestore.scrollY - scrollBefore) < 250, `Scroll should remain near ${scrollBefore}, got ${afterRestore.scrollY}`);

  // Anchor disappearance fallback: open ad 31, revoke ad 31 -> closes and restores focus to surviving neighbor!
  await page.locator('[data-ad-id="31"]').click();
  await page.waitForSelector('[data-testid="market-detail-modal"]');
  await page.evaluate(async () => {
    window.__marketState.revokedAdIds.add('31');
    await window.__marketStoreRef.syncMarket();
  });
  await page.waitForTimeout(100);
  const neighborFocus = await page.evaluate(() => document.activeElement?.getAttribute('data-ad-id'));
  assert.ok(neighborFocus && neighborFocus !== '31', `Expected neighbor focus after anchor 31 vanished, got ${neighborFocus}`);

  // --- N01: Recoverable error & retry + Account switch isolation ---
  await page.evaluate(async () => {
    window.__marketState.forceErrorOnce = true;
    await window.__marketStoreRef.loadTab('MARKET', { reset: true });
  });
  await page.waitForSelector('[data-testid="market-error"]');
  await page.click('[data-testid="market-retry"]');
  await page.waitForSelector('[data-testid="market-grid"]');

  // Switch account on same browser -> purges private memory & swaps balance!
  await page.evaluate(() => window.__setTestUser('acct-beta'));
  await page.waitForFunction(() =>
    (document.querySelector('[data-testid="market-balance"]')?.textContent || '').includes('40\u202F000'),
  );
  assert.equal(await page.locator('[data-testid="tab-diode-MY_ADS"]').count(), 0);
  assert.equal(await page.locator('[data-testid="tab-diode-MY_OFFERS"]').count(), 0);

  // Switch back to acct-alpha for mobile screenshot
  await page.evaluate(async () => {
    window.__marketState.revokedAdIds.clear();
    window.__setTestUser('acct-alpha');
  });
  await page.waitForFunction(() =>
    (document.querySelector('[data-testid="market-balance"]')?.textContent || '').includes('9\u202F007'),
  );

  // --- N09 & N10: Smallest supported mobile viewport (375x812) ---
  await page.setViewportSize({ width: 375, height: 812 });
  await page.evaluate(() => window.scrollTo(0, 0));
  await page.waitForTimeout(250);
  const noHorizontalOverflow = await page.evaluate(
    () => document.documentElement.scrollWidth <= window.innerWidth + 1,
  );
  assert.equal(noHorizontalOverflow, true, 'Mobile 375px layout must not overflow horizontally');
  await capture('09-grille-mobile-375.png', {
    screen: 'Grille Marché (largeur minimale mobile)',
    viewport: '375x812',
    state: 'Rendu mobile sans débordement horizontal, cartes centrées et commandes tactiles',
    scenarios: ['N09', 'N10'],
    simulated: true,
  });

  await page.evaluate(async () => {
    window.__marketState.ad8DecisionMode = false;
    await window.__marketStoreRef.loadTab('MARKET',{reset:true});
  });
  for (const id of ['8','1','2']) {
    await page.locator(`[data-ad-id="${id}"]`).evaluate(el => el.scrollIntoView({block:'center'}));
    await capture(`12-mobile-${id}.png`, {viewport:'375x812', simulated:true});
  }
  await page.locator('[data-ad-id="2"] button[aria-label^="Voir"]').tap();
  await page.waitForSelector('.wishes-popover');
  await capture('13-tactile.png',{viewport:'375x812',simulated:true});
  await page.locator('[data-ad-id="2"] button[aria-label^="Voir"]').tap();
  await page.setViewportSize({width:1440,height:900});
  assert.deepEqual(await page.evaluate(async () => {
    const test = async (id, model) => (await window.__marketApi('/inazuma/market/ads?modelId='+model+'&isFoil=true')).items.some(a=>a.id===id);
    return [await test('2','104'), await test('7','101')];
  }),[true,false]);
  for (const id of ['2','8']) {
    await page.evaluate(async () => {
      window.__marketState.ad8DecisionMode = false;
      await window.__marketStoreRef.loadTab('MARKET',{reset:true});
    });
    await page.locator(`[data-ad-id="${id}"]`).click();
    await page.waitForSelector('[data-testid$="-detail-content"]');
    await page.evaluate(async id => {
      const state = window.__marketState;
      if (id === '8') state.ad8DecisionMode = true;
      else Object.assign(state.ads.find(a=>a.id===id),{state:'AWAITING_DECISION',decisionAt:new Date(Date.parse(state.serverTime)+3600000).toISOString()});
      await window.__marketStoreRef.syncMarket();
    },id);
    await page.waitForSelector(`[data-neutral-ad-id="${id}"]`);
    assert.equal(await page.evaluate(()=>window.__marketStoreRef.openDetail.data.state),'AWAITING_DECISION');
    await page.mouse.move(2,2);
    await page.waitForTimeout(300);
    await capture(`14-decision-${id}.png`,{viewport:'1440x900',simulated:true});
    await page.click('[data-testid="close-detail"]');
  }

  // Replay the page races with Vue mounted, using a complete projected auction.
  const checks = await page.evaluate(async () => {
    window.scrollTo(0,0);
    const store = window.__marketStoreRef;
    const api = window.__marketApi;
    const original = await api('/inazuma/market/ads?tab=MARKET');
    const template = original.items.find(item => item.id === '9');
    const items = Array.from({length:96}, (_,i) => ({...template,id:String(i+1)}));
    let mode = 'overlap';
    let gate;
    const render = () => new Promise(resolve => requestAnimationFrame(()=>resolve()));
    const grid = () => [...document.querySelectorAll('[data-ad-id]')].map(el=>el.dataset.adId);
    window.__marketApi = async (endpoint, opts) => {
      if (!endpoint.startsWith('/inazuma/market/ads?')) return api(endpoint,opts);
      const q = new URLSearchParams(endpoint.split('?')[1]);
      const ids = q.get('ids')?.split(',');
      const offset = Number(q.get('cursor') || 0);
      const rows = ids ? items.filter(ad=>ids.includes(ad.id)) :
        mode === 'overlap' ? items.slice(offset,offset+2) : items.slice(offset,offset+24);
      const response = ids ? {serverTime:original.serverTime,items:rows,
        members:{MARKET:rows.map(ad=>ad.id),MY_ADS:[],MY_OFFERS:[],FAVORITES:[]}} :
        {...original,items:rows,reconstructed:mode==='overlap' && offset>0,
          nextCursor:mode==='overlap' ? (offset ? null : '1') : (offset+24<items.length?String(offset+24):null)};
      const snapshot = structuredClone(response);
      if (gate) await gate.promise;
      return snapshot;
    };
    const reset = () => store.loadTab('MARKET',{reset:true});
    await reset();
    await store.loadMore();
    await render();
    const overlap = grid();
    mode = 'normal';
    await reset();
    await store.loadMore();
    await store.loadMore();
    await render();
    const loaded = grid().length;
    items.splice(69,1);
    await store.syncMarket();
    await render();
    const neighbors = grid().slice(68,70);
    const late = gate = Promise.withResolvers();
    const request = reset();
    store.purgeInaccessibleAd('1');
    late.resolve();
    await request;
    await render();
    const restored = grid().includes('1');
    gate = undefined;
    await reset();
    items[0].version = '2';
    const old = gate = Promise.withResolvers();
    const pending = store.syncMarket();
    gate = undefined;
    items[0].version = '3';
    await store.syncMarket();
    old.resolve();
    await pending;
    window.__marketApi = api;
    return {overlap,loaded,neighbors,restored,version:store.currentTabMemory.slots[0].ad.version};
  });
  assert.deepEqual(checks,{overlap:['1','2','3'],loaded:72,neighbors:['69','71'],restored:false,version:'3'});

  await page.evaluate(async () => {
    const store = window.__marketStoreRef;
    await store.loadTab('MARKET',{reset:true});
    await window.__router.push('/inazuma/home');
    window.__marketState.revokedAdIds.add('1');
    await window.__router.push('/inazuma/market');
  });
  await page.waitForSelector('[data-neutral-ad-id="1"]');
  assert.equal(await page.locator('[data-ad-id="1"]').count(),0);
  await page.evaluate(() => {
    window.__marketState.revokedAdIds.add('4');
    window.dispatchEvent(new Event('online'));
  });
  await page.waitForSelector('[data-neutral-ad-id="4"]');

  // P01, P02, P08, P09, P11, P13. These extra responses are simulated.
  await page.evaluate(()=>{
    const api=window.__marketApi;
    window.__marketApi=async (path,options)=>{
      if(path.endsWith('/inventory')){
        const copy=(id,modelId,locked=false)=>({cardId:String(id),modelId,locked,instanceNumber:id,
          isFavorite:false,isFoil:false,isFullArt:false,isPrismatic:false,isMaxed:false,isUpgraded:false});
        return {lot:16,cards:[copy(1,'101',!!window.__lock),copy(2,'102',true),
          ...[3,4,5,6,7].map(n=>copy(n,'103',n!==7))]};
      }
      if(path.endsWith('/operations'))return {...await api(path,options),validMinutes:5,minimumMinutes:35,startLimitMinutes:480,endLimitMinutes:1200};
      if(path.endsWith('/auctions')){
        if(window.__success){
          window.__writes=(window.__writes||0)+1;
          window.__marketState.forceErrorOnce=true;
          return {ok:true};
        }
        window.__lock=true;
        throw {status:409,code:'card_engaged'};
      }
      return api(path,options);
    };
  });
  const clickTab=id=>page.click('[data-testid="tab-'+id+'"]');
  const btn=name=>page.getByRole('button',{name,exact:true});
  const pick=async i=>{
    await btn('＋ Carte').click();
    await page.locator('dialog[open] .grid button').nth(i).click();
  };
  await clickTab('PUBLISH');
  await btn('Échange').click();
  // Negative control in wish selector (simulated): unavailable model 103 (Homonyme) excluded; available null-rarity 104 present
  await btn('Ajouter un souhait').click();
  await page.locator('dialog[open] .grid button').first().waitFor({ state: 'visible' });
  assert.equal(await page.locator('dialog[open] .grid button').filter({ hasText: 'Homonyme' }).count(), 0, 'Modèle indisponible 103 exclu du sélecteur de souhaits simulé');
  assert.equal(await page.locator('dialog[open] .grid button').filter({ hasText: 'Meneur Sans Rareté' }).count(), 1, 'Modèle disponible sans rareté 104 présent dans le sélecteur de souhaits simulé');
  await page.keyboard.press('Escape');
  await pick(1);
  assert.equal(await page.locator('dialog[open] tr[aria-disabled=true]').count(),1);
  await page.keyboard.press('Escape');
  await pick(2);
  assert.equal(await page.locator('dialog[open] tr').count(),5);
  assert.equal(await page.locator('dialog[open] tr[aria-disabled=false]').count(),1);
  await page.keyboard.press('Escape');
  await pick(0);
  await btn('Retirer cet exemplaire').waitFor();
  await btn('Enchère').click();
  assert.equal(await btn('Retirer cet exemplaire').count(),0);
  await pick(0);
  await page.getByLabel('Prix de départ').fill('42');
  await page.getByLabel('Prix de réserve',{exact:true}).fill('42');
  await page.getByLabel('Publier anonymement').check();
  assert.equal(await page.getByLabel('Durée (HH:MM)').inputValue(),'00:35');
  await btn('Publier').click();
  await page.evaluate(()=>window.__setTestUser('acct-beta'));
  await page.waitForFunction(()=>window.__marketStoreRef.accountId==='acct-beta');
  await clickTab('PUBLISH');
  await btn('Enchère').click();
  assert.equal(await page.getByLabel('Prix de départ').inputValue(),'');
  assert.equal(await page.getByLabel('Publier anonymement').isChecked(),false);
  await page.evaluate(()=>window.__setTestUser('acct-alpha'));
  await page.waitForFunction(()=>window.__marketStoreRef.accountId==='acct-alpha');
  await clickTab('PUBLISH');
  assert.equal(await page.getByLabel('Prix de départ').inputValue(),'42');
  await btn('Publier').click();
  await btn('Confirmer').click();
  await page.getByText('Un exemplaire est devenu indisponible.').waitFor();
  await page.waitForFunction(()=>document.querySelector('.publish small')?.textContent.includes('Verrouillé'));
  assert.equal(await btn('Publier').isDisabled(),true);
  assert.equal(await page.getByLabel('Prix de départ').inputValue(),'42');
  await btn('Réinitialiser').click();
  await btn('Échange').click();
  assert.equal(await page.getByLabel('Publier anonymement').isChecked(),true);

  await clickTab('MY_ADS');
  await page.evaluate(()=>{window.__success=true;window.__lock=false});
  await clickTab('PUBLISH');
  await btn('Échange').click();
  await btn('Enchère').click();
  await pick(0);
  await page.getByLabel('Prix de départ').fill('42');
  await page.getByLabel('Prix de réserve',{exact:true}).fill('42');
  await btn('Publier').click();
  await btn('Confirmer').click();
  await page.click('[data-testid="market-retry"]');
  await page.waitForSelector('[data-testid="market-grid"]');
  assert.equal(await page.evaluate(()=>window.__writes),1);
  assert.equal(await page.evaluate(()=>sessionStorage.getItem('market.publish.v1.acct-alpha')),null);

  // --- Reprise 06 simulated browser verifications: R1, R2, R3, R4 (Europe/Paris), P02 live cooldown, P08 corrupt draft, P14 loss of canEditWishes ---
  // 1) R2 simulated: 2-page MARKET with anchor & scroll -> PUBLISH -> click real Actualiser with changed stock (card locked during confirmation -> neutralized!), error then recovery, return to MARKET anchor!
  await page.evaluate(() => {
    window.__lock = false;
    window.__invFailOnce = false;
    window.__marketApiOrig = window.__marketApi;
    window.__marketApi = async (path, options) => {
      if (path.endsWith('/inventory')) {
        if (window.__invFailOnce) {
          window.__invFailOnce = false;
          throw new Error('Panne inventaire');
        }
        const now = window.__marketStoreRef.serverNowMs || Date.parse(window.__marketState.serverTime);
        const copy = (id, modelId, locked = false, availableAt = null) => ({
          cardId: String(id),
          modelId,
          locked,
          availableAt,
          instanceNumber: id,
          isFavorite: false,
          isFoil: false,
          isFullArt: false,
          isPrismatic: false,
          isMaxed: false,
          isUpgraded: false,
        });
        return {
          lot: 16,
          cards: [
            copy(1, '101', !!window.__lock),
            copy(2, '102', true),
            copy(8, '102', false, window.__shortCooldownIso || null),
            ...[3, 4, 5, 6, 7].map((n) => copy(n, '103', n !== 7)),
          ],
        };
      }
      if (path.endsWith('/auctions') && window.__delayAuctionPost) {
        return await window.__delayAuctionPost(options.body);
      }
      if (path.endsWith('/cancel') && window.__failCancelOnce) {
        window.__failCancelOnce = false;
        throw new Error('Réponse perdue sur annulation');
      }
      return window.__marketApiOrig(path, options);
    };
  });

  await clickTab('MARKET');
  await page.evaluate(async () => {
    await window.__marketStoreRef.loadTab('MARKET', { reset: true });
    await window.__marketStoreRef.loadMore('MARKET');
  });
  await page.locator('[data-ad-id="15"]').scrollIntoViewIfNeeded();
  const marketScrollBefore = await page.evaluate(() => window.scrollY);
  assert.ok(marketScrollBefore > 200, `Expected real scroll before Publish, got ${marketScrollBefore}`);
  // Click tab-PUBLISH without Playwright auto-scrolling back to y=0 first so captureAnchor records real scrollY
  await page.locator('[data-testid="tab-PUBLISH"]').evaluate((el) => el.click());
  await page.waitForSelector('[data-testid="tab-PUBLISH"][aria-selected="true"]');
  const capturedBeforeRefresh = await page.evaluate(() => ({
    anchorId: window.__marketStoreRef.tabMemory.MARKET.anchorId,
    scrollY: window.__marketStoreRef.tabMemory.MARKET.scrollY,
    count: window.__marketStoreRef.tabMemory.MARKET.slots.length,
  }));
  assert.ok(capturedBeforeRefresh.anchorId && capturedBeforeRefresh.scrollY > 200);
  await btn('Enchère').click();
  await pick(0);
  await page.getByLabel('Prix de départ').fill('555');
  await page.getByLabel('Prix de réserve', { exact: true }).fill('777');
  await btn('Publier').click();
  await page.locator('dialog[open]').waitFor();
  // Server locks card 1; click real Actualiser button -> confirmation neutralized, card flagged locked, fields preserved, hidden MARKET untouched!
  await page.evaluate(() => { window.__lock = true; });
  await page.locator('[data-testid="market-refresh"]').evaluate((el) => el.click());
  await page.waitForFunction(() => !document.querySelector('dialog[open]'));
  await page.waitForFunction(() => document.querySelector('.publish small')?.textContent?.includes('Verrouillé'));
  assert.equal(await page.getByLabel('Prix de départ').inputValue(), '555');
  assert.equal(await page.getByLabel('Prix de réserve', { exact: true }).inputValue(), '777');
  await capture('S-r2-inventaire-actualise.png', {
    screen: 'Actualisation de l’inventaire en publication (R2)',
    viewport: '1440x900',
    state: 'Exemplaire devenu verrouillé identifié, confirmation neutralisée, saisie et grille cachée préservées',
    scenarios: ['R2', 'P11'],
    simulated: true,
  });
  // Error on Actualiser then recovery
  await page.evaluate(() => { window.__invFailOnce = true; window.__lock = false; });
  await page.click('[data-testid="market-refresh"]');
  await page.waitForSelector('[data-testid="publish-retry-read"]');
  await page.click('[data-testid="market-refresh"]');
  await page.waitForSelector('[data-testid="publish-retry-read"]', { state: 'detached' });
  assert.equal(await btn('Publier').isDisabled(), false);
  // Return to hidden MARKET: 2 pages, exact anchor & scrollY intact!
  const hiddenState = await page.evaluate(() => {
    const m = window.__marketStoreRef.tabMemory.MARKET;
    return { count: m.slots.length, anchorId: m.anchorId, scrollY: m.scrollY };
  });
  assert.equal(hiddenState.count, capturedBeforeRefresh.count);
  assert.equal(hiddenState.anchorId, capturedBeforeRefresh.anchorId);
  assert.equal(hiddenState.scrollY, capturedBeforeRefresh.scrollY);
  await clickTab('MARKET');
  const restoredScroll = await page.evaluate(() => window.scrollY);
  assert.ok(Math.abs(restoredScroll - capturedBeforeRefresh.scrollY) < 250, `Expected restored scroll near ${capturedBeforeRefresh.scrollY}, got ${restoredScroll}`);
  await clickTab('PUBLISH');

  // 2) P02 live cooldown expiration in open UserCardList (while locked card stays locked!)
  await page.evaluate(() => {
    window.__shortCooldownIso = new Date(window.__marketStoreRef.serverNowMs + 1600).toISOString();
  });
  await page.click('[data-testid="market-refresh"]');
  await page.waitForTimeout(150);
  await btn('Échange').click();
  await pick(1); // model 102 has card 2 (locked) + card 8 (1.6s cooldown)
  assert.equal(await page.locator('dialog[open] tr[aria-disabled=true]').count(), 2);
  await page.waitForFunction(() => document.querySelectorAll('dialog[open] tr[aria-disabled=false]').length === 1, null, { timeout: 5000 });
  assert.equal(await page.locator('dialog[open] tr[aria-disabled=true]').count(), 1, 'Le verrou persistant reste indisponible');
  await page.locator('dialog[open] tr[aria-disabled=false]').first().click();
  await page.getByText('Terminer · 1/16').click();

  // 3) R3 simulated in Chrome: depart PUBLISH before ack -> resolve {ok:true} -> reopen PUBLISH (no replay!) + A->B->A during in-flight POST!
  await btn('Enchère').click();
  await pick(0);
  await page.getByLabel('Prix de départ').fill('123');
  await page.getByLabel('Prix de réserve', { exact: true }).fill('123');
  await page.evaluate(() => {
    window.__ackDeferred = Promise.withResolvers();
    window.__delayAuctionPost = () => window.__ackDeferred.promise;
  });
  await btn('Publier').click();
  await btn('Confirmer').click();
  await page.waitForTimeout(100);
  await clickTab('MARKET');
  await page.evaluate(() => window.__ackDeferred.resolve({ ok: true }));
  await page.waitForTimeout(150);
  await clickTab('PUBLISH');
  assert.equal(await page.locator('[data-testid="publish-pending-replay"]').count(), 0, 'R3: aucun renvoi proposé après accusé tardif');

  // Seller cancel replay banner identifies action clearly + P14 loss of canEditWishes during wish edition
  await clickTab('MY_ADS');
  await page.locator('[data-ad-id="3"]').click();
  await page.waitForSelector('[data-testid="trade-detail-content"]');
  await page.evaluate(() => { window.__failCancelOnce = true; });
  await btn('Annuler l’annonce').click();
  await btn('Confirmer').click();
  await page.waitForSelector('[data-testid="seller-pending-replay"]');
  const sellerReplayText = await page.locator('[data-testid="seller-pending-replay"]').innerText();
  assert.ok(sellerReplayText.includes('Annulation de l’annonce'), `Action vendeur explicite attendue: ${sellerReplayText}`);
  await btn('Abandonner la reprise').click();
  await btn('Modifier les souhaits').click();
  await page.waitForSelector('button:has-text("Enregistrer les souhaits")');
  await page.evaluate(() => {
    window.__marketStoreRef.openDetail.data = { ...window.__marketStoreRef.openDetail.data, canEditWishes: false };
  });
  await page.waitForSelector('button:has-text("Enregistrer les souhaits")', { state: 'detached' });
  assert.equal(await btn('Modifier les souhaits').count(), 0);
  await page.click('[data-testid="close-detail"]');

  // 4) P08 corrupt draft recovery in browser
  await page.evaluate(() => {
    sessionStorage.setItem('market.publish.v1.acct-alpha', '{corrompu');
  });
  await clickTab('PUBLISH');
  await page.waitForSelector('[data-testid="publish-alert"]');
  assert.ok((await page.locator('[data-testid="publish-alert"]').innerText()).includes('Brouillon illisible'));

  // 5) R4 in dedicated Europe/Paris Playwright context (25 Oct 2026 single & double occurrence + 29 Mar 2026 gap)
  const parisCtx = await browser.newContext({
    viewport: { width: 1440, height: 900 },
    timezoneId: 'Europe/Paris',
    hasTouch: true,
    reducedMotion: 'reduce',
  });
  const parisPage = await parisCtx.newPage();
  parisPage.setDefaultTimeout(6000);
  parisPage.on('pageerror', (e) => pageErrors.push(e.message));
  await parisPage.route('**/market-fixture.html*', (r) =>
    r.fulfill({
      contentType: 'text/html',
      body: '<!doctype html><html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"></head><body class="bg-gray-900 text-white"><div id="app"></div></body></html>',
    }),
  );
  await parisPage.route('**/images/inz-tcg/**', (route) => {
    const url = new URL(route.request().url());
    const rel = url.pathname.replace(/^\/images\/inz-tcg\//, '');
    return route.fulfill({ path: resolve(assetsRoot, rel) });
  });
  await parisPage.goto('http://127.0.0.1:5491/market-fixture.html');
  await mountMarketApp(parisPage, '/inazuma/market');
  await parisPage.evaluate(() => {
    window.__postedBeginAt = [];
    const baseApi = window.__marketApi;
    window.__marketApi = async (path, options) => {
      if (path.endsWith('/inventory')) {
        return {
          lot: 16,
          cards: [{ cardId: '1', modelId: '101', locked: false, availableAt: null, instanceNumber: 1, isFavorite: false, isFoil: false, isFullArt: false, isPrismatic: false, isMaxed: false, isUpgraded: false }],
        };
      }
      if (path.endsWith('/operations')) {
        return {
          operationId: '01950000-0000-8000-8000-000000000042',
          serverTime: window.__parisNow || '2026-10-25T01:10:00.000Z',
          validMinutes: 60,
          minimumMinutes: 30,
          startLimitMinutes: 720,
          endLimitMinutes: 1440,
        };
      }
      if (path.endsWith('/auctions')) {
        window.__postedBeginAt.push(JSON.parse(options.body));
        return { ok: true };
      }
      return baseApi(path, options);
    };
  });
  // Case A: 2026-10-25 01:10 UTC (02:10 CET) -> 02:30 resolves automatically to 01:30 UTC (max 23:40), NO extra radio control!
  await parisPage.evaluate(() => { window.__parisNow = '2026-10-25T01:10:00.000Z'; });
  await parisPage.click('[data-testid="tab-PUBLISH"]');
  await parisPage.getByRole('button', { name: 'Enchère', exact: true }).click();
  await parisPage.getByRole('button', { name: '＋ Carte', exact: true }).click();
  await parisPage.locator('dialog[open] .grid button').first().click();
  await parisPage.getByLabel('Prix de départ').fill('100');
  await parisPage.getByLabel('Prix de réserve', { exact: true }).fill('100');
  await parisPage.getByLabel('Durée (HH:MM)').fill('24:00');
  await parisPage.getByLabel('Programmer le début').check();
  await parisPage.locator('input[type=datetime-local]').fill('2026-10-25T02:30');
  assert.equal(await parisPage.locator('[data-testid="schedule-occurrence-picker"]').count(), 0);
  assert.equal(await parisPage.getByLabel('Durée (HH:MM)').inputValue(), '23:40');
  await parisPage.getByRole('button', { name: 'Publier', exact: true }).click();
  await parisPage.getByRole('button', { name: 'Confirmer', exact: true }).click();
  await parisPage.waitForFunction(() => window.__postedBeginAt.length === 1);
  assert.equal(await parisPage.evaluate(() => window.__postedBeginAt[0].beginAt), '2026-10-25T01:30:00.000Z');
  assert.equal(await parisPage.evaluate(() => window.__postedBeginAt[0].durationMinutes), 1420);

  // Case B: 2026-10-24 22:00 UTC (00:00 CEST) -> 02:30 has 2 valid occurrences -> UTC+2 / UTC+1 picker shown!
  await parisPage.evaluate(() => { window.__parisNow = '2026-10-24T22:00:00.000Z'; });
  await parisPage.click('[data-testid="tab-PUBLISH"]');
  await parisPage.getByRole('button', { name: 'Enchère', exact: true }).click();
  await parisPage.getByRole('button', { name: '＋ Carte', exact: true }).click();
  await parisPage.locator('dialog[open] .grid button').first().click();
  await parisPage.getByLabel('Prix de départ').fill('100');
  await parisPage.getByLabel('Prix de réserve', { exact: true }).fill('100');
  await parisPage.getByLabel('Durée (HH:MM)').fill('24:00');
  await parisPage.getByLabel('Programmer le début').check();
  await parisPage.locator('input[type=datetime-local]').fill('2026-10-25T02:30');
  await parisPage.waitForSelector('[data-testid="schedule-occurrence-picker"]');
  assert.equal(await parisPage.getByRole('button', { name: 'Publier', exact: true }).isDisabled(), true);
  await parisPage.locator('[data-utc="2026-10-25T01:30:00.000Z"]').click();
  assert.equal(await parisPage.getByLabel('Durée (HH:MM)').inputValue(), '20:30');
  await parisPage.screenshot({ path: resolve(visualDir, 'S-r4-repli-horaire.png') });
  visualsIndex.push({
    file: 'S-r4-repli-horaire.png',
    screen: 'Programmation pendant le repli horaire (Europe/Paris, R4)',
    viewport: '1440x900',
    state: 'Double occurrence 02:30 UTC+2 / UTC+1 sélectionnable et durée réduite à 20:30',
    scenarios: ['R4', 'P07'],
    simulated: true,
  });
  await parisPage.getByRole('button', { name: 'Publier', exact: true }).click();
  assert.ok((await parisPage.locator('[data-testid="confirm-start"]').innerText()).includes('UTC+1'));
  await parisPage.getByRole('button', { name: 'Confirmer', exact: true }).click();
  await parisPage.waitForFunction(() => window.__postedBeginAt.length === 2);
  assert.equal(await parisPage.evaluate(() => window.__postedBeginAt[1].beginAt), '2026-10-25T01:30:00.000Z');
  assert.equal(await parisPage.evaluate(() => window.__postedBeginAt[1].durationMinutes), 1230);

  // Case C: 2026-03-29 00:15 UTC (01:15 CET) -> 02:30 spring-forward gap refused!
  await parisPage.evaluate(() => { window.__parisNow = '2026-03-29T00:15:00.000Z'; });
  await parisPage.click('[data-testid="tab-PUBLISH"]');
  await parisPage.getByRole('button', { name: 'Enchère', exact: true }).click();
  await parisPage.getByRole('button', { name: '＋ Carte', exact: true }).click();
  await parisPage.locator('dialog[open] .grid button').first().click();
  await parisPage.getByLabel('Prix de départ').fill('100');
  await parisPage.getByLabel('Prix de réserve', { exact: true }).fill('100');
  await parisPage.getByLabel('Programmer le début').check();
  await parisPage.locator('input[type=datetime-local]').fill('2026-03-29T02:30');
  assert.ok((await parisPage.locator('[data-testid="publish-invalid"]').innerText()).includes('n’existe pas'));
  assert.equal(await parisPage.getByRole('button', { name: 'Publier', exact: true }).isDisabled(), true);
  await parisCtx.close();

  // Unauthenticated state check
  await page.evaluate(() => window.__setTestUser(null));
  await page.waitForSelector('[data-testid="market-unauthenticated"]');

  assert.deepEqual(pageErrors, [], `Unexpected page errors: ${pageErrors.join('; ')}`);
  assert.deepEqual(consoleErrors, [], `Unexpected console errors: ${consoleErrors.join('; ')}`);

  writeFileSync(resolve(visualDir, 'index.json'), JSON.stringify(visualsIndex, null, 2), 'utf8');
  console.log(`Market browser checks passed (${visualsIndex.length} screenshots captured)`);
  }
} finally {
  await browser.close();
  await server.close();
}
