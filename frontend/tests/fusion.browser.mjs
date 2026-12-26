// Run from frontend with playwright-core available to Node and Chrome installed.
import { createServer } from 'vite';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import { resolve } from 'node:path';
import assert from 'node:assert/strict';
const { chromium } = createRequire(import.meta.url)('playwright-core');
const server = await createServer({
  server: { host: '127.0.0.1', port: 5488, strictPort: true },
  plugins: [
    {
      name: 'fusion-fixture',
      enforce: 'pre',
      load(id) {
        if (id.endsWith('/api/api.ts')) return 'export const apiCall = (...args) => window.api(...args)';
        if (id.endsWith('/authStore.ts')) return 'export const useAuthStore=()=>({user:{id:"u"}})';
      },
    },
  ],
});
await server.listen();
const browser = await chromium.launch({ channel: 'chrome' });
try {
  const page = await browser.newPage({ viewport: { width: 1250, height: 975 }, hasTouch: true });
  page.setDefaultTimeout(4000);
  const errors = [];
  page.on('pageerror', (e) => {
    errors.push(e.message);
    console.error(e);
  });
  await page.route('**/fixture.html*', (r) =>
    r.fulfill({
      contentType: 'text/html',
      body: '<meta name="viewport" content="width=device-width"><div id="app"></div>',
    }),
  );
  await page.route('**/fixture.jpg', (r) =>
    r.fulfill({
      path: resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg/cards/la_brute_fullart.jpg'),
    }),
  );
  await page.route('**/feu.jpg', (r) =>
    r.fulfill({
      path: resolve(
        '../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg',
      ),
    }),
  );
  await page.route('**/transparent.png', (r) =>
    r.fulfill({
      path: resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg/teams/raimon.png'),
    }),
  );
  async function mount(query = '', gallery = false) {
    await page.goto('http://127.0.0.1:5488/fixture.html' + query);
    await page.evaluate(async (gallery) => {
      await import('/node_modules/bootstrap/dist/css/bootstrap.min.css');
      await import('/src/lib/styles/style.css');
      const base = '/src/modules/inazuma-tcg/';
      const models = [1, 2, 3].map((id) => ({
        id,
        playerId: 1,
        isAvailable: true,
        canBeFullArt: id === 1,
        rarityId: 1,
        title: 'La Brute',
        teams: [{ teamId: 1 }],
        techniquesIds: [],
        strike: 97,
        attack: 65,
        defense: 83,
        speed: 71,
        physical: 95,
        agility: 78,
        imageUrl: location.origin + '/fixture.jpg',
      }));
      if (location.search.includes('long'))
        Object.assign(models[0], {
          title: 'L’Attaquant de Feu',
          imageUrl: location.origin + '/feu.jpg',
          strike: 90,
          attack: 75,
          defense: 50,
          speed: 75,
          physical: 75,
          agility: 75,
        });
      const copies = Array.from({ length: 10 }, (_, i) => ({
        id: i + 1,
        instanceNumber: i + 1,
        card: models[i < 8 ? 0 : i - 7],
        modelId: i < 8 ? 1 : i - 6,
        techniquesLearnt: [],
        isFavorite: i === 1,
        isLocked: i === 9,
        isFoil: i === 6,
        isFullArt: i === 6,
        isPrismatic: i === 6,
      }));
      if (location.search.includes('long'))
        for (let i = 11; i <= 55; i++) copies.push({ ...copies[0], id: i, instanceNumber: i });
      if (location.search.includes('lastFinish')) Object.assign(copies[0], { isPrismatic: true, isFullArt: true });
      window.calls = 0;
      window.api = async (url, options) => {
        if (url.endsWith('fusion')) {
          window.calls++;
          const body = JSON.parse(options.body);
          if (window.sale) {
            copies.splice(
              copies.findIndex((c) => c.id === body.donors[0]),
              1,
            );
          } else if (window.conflict) {
            copies.find((c) => c.id === body.donors[0]).isLocked = true;
            window.conflict = false;
          } else {
            for (const id of body.donors)
              copies.splice(
                copies.findIndex((c) => c.id === id),
                1,
              );
            copies.find((c) => c.id === body.target)[body.effect] = true;
          }
          throw Error('lost response');
        }
        if (url.endsWith('appearances')) {
          if (window.offline) throw Error('offline');
          return structuredClone(copies);
        }
        if (url.endsWith('lineups/inventory'))
          return {
            cards: structuredClone(copies).map((c) => ({ ...c, eligibility: { player: 1 } })),
            cells: [{ id: 1, x: 50, y: 50, isEditable: true, zone: { id: 1, label: 'Terrain' }, type: { id: 1, label: 'Field' } }],
            targets: Object.fromEntries(copies.map((c) => [c.id, [1]])),
            techniques: {},
          };
        if (url.endsWith('lineups/new'))
          return { team: null, draft: { title: 'Equipe Test', slots: [] }, reasons: [], complete: false };
        if (url.endsWith('onlyAvailable=true') || url.endsWith('players/1/cards')) return models;
        if (url.includes('players/cards/'))
          return structuredClone(copies.filter((c) => c.modelId === Number(url.at(-1))));
        if (url.endsWith('/players'))
          return [
            {
              id: 1,
              player: { id: 1, name: 'La Brute', elementId: 1 },
              positionId: 1,
              secondPositionId: 1,
              techniquesIds: [],
            },
          ];
        if (url.endsWith('/rarities'))
          return [
            {
              id: 1,
              level: 1,
              colorClass: 'yellow-400',
              fusionCost: Number(new URLSearchParams(location.search).get('cost')) || 3,
            },
          ];
        if (url.endsWith('/positions'))
          return [{ id: 1, label: location.search.includes('long') ? 'ATT' : 'DEF' }];
        return [
          {
            id: 1,
            label: location.search.includes('long') ? 'Feu' : 'Bois',
            name: 'Bois',
            imageUrl: location.origin + '/transparent.png',
          },
        ];
      };
      const { default: Fusion } = await import(base + 'views/Fusion.vue');
      const { default: Collection } = await import(base + 'views/Collection.vue');
      const { default: LineupEditor } = await import(base + 'views/LineupEditor.vue');
      const dep = (name) =>
        import(performance.getEntriesByType('resource').find((r) => r.name.includes('/' + name + '.js?')).name);
      const { createApp, h } = await dep('vue');
      const { createPinia } = await dep('pinia');
      const { createRouter, createMemoryHistory, RouterView } = await dep('vue-router');
      const router = createRouter({
        history: createMemoryHistory(),
        routes: [
          { path: '/', name: 'InazumaFusion', component: Fusion },
          { name: 'InazumaMyCollection', path: '/inazuma/collection/me', component: Collection },
          { name: 'InazumaLineupEditor', path: '/inazuma/lineups/:id', component: LineupEditor },
        ],
      });
      await router.push('/' + location.search);
      window.router = router;
      if (gallery) {
        const { default: Basic } = await import(base + 'components/PlayerCardBasic.vue');
        const { default: Full } = await import(base + 'components/PlayerCardFullArt.vue');
        const app = createApp({
          render: () =>
            h(
              'div',
              {
                style:
                  'display:grid;grid-template-columns:repeat(4,180px);gap:20px;padding:20px;background:#111827',
              },
              Array.from({ length: location.search ? 128 : 8 }, (_, i) =>
                h(i & 4 ? Full : Basic, {
                  card: {
                    ...models[0],
                    imageUrl: location.origin + (i < 4 ? '/transparent.png' : '/fixture.jpg'),
                    isFullArt: !!(i & 4),
                    isFoil: !!(i & 1),
                    isPrismatic: !!(i & 2),
                  },
                  disableHover: true,
                  detailed: i < 8,
                }),
              ),
            ),
        });
        app.use(createPinia());
        await (await import(base + 'utils/loadStores.ts')).loadStores();
        app.mount('#app');
      } else createApp(RouterView).use(createPinia()).use(router).mount('#app');
    }, gallery);
  }
  await mount('', true);
  const save = (name) => page.screenshot({ path: resolve(tmpdir(), name + '.png') });
  await page.setViewportSize({ width: 820, height: 550 });
  await page.waitForTimeout(500);
  await save('fusion-gallery');
  const sharedLights = page.locator('.foil-light');
  const styles = await sharedLights.evaluateAll(nodes => nodes.map(n => {
    const s = getComputedStyle(n);
    return [s.backgroundImage,s.backgroundSize,s.filter,s.mixBlendMode,s.opacity,s.animationName,s.animationDuration,s.animationTimingFunction];
  }));
  assert.ok(styles.every(s => JSON.stringify(s) === JSON.stringify(styles[0])));
  const cycle = sharedLights.first();
  const phases = [];
  const start = await cycle.evaluate(
    (n) => n.getAnimations().find((a) => a.animationName === 'foil-sweep').currentTime,
  );
  for (let i = 0; i < 5; i++) {
    phases.push(await cycle.evaluate((n) => getComputedStyle(n).backgroundPosition));
    await save('reverse-' + i);
    if (i < 4) await page.waitForTimeout(2400);
  }
  await page.waitForTimeout(500);
  assert.ok(
    await cycle.evaluate(
      (n, t) => n.getAnimations().find((a) => a.animationName === 'foil-sweep').currentTime - t >= 10000,
      start,
    ),
  );
  assert.ok(new Set(phases).size >= 4);
  assert.equal(await cycle.evaluate((n) => getComputedStyle(n).animationDuration), '10s');

  const opacity = (el) => el.evaluate((n) => Number(getComputedStyle(n).opacity));
  const lights = page.locator('.foil-light');
  for (let i = 0; i < 4; i++) {
    const light = lights.nth(i);

    assert.ok(Math.abs((await opacity(light)) - 0.35) < 0.001);
    await light.locator('..').hover({ position: { x: 50, y: 82 } });
    await page.waitForTimeout(470);
    assert.ok(Math.abs((await opacity(light)) - 0.5) < 0.001);
    if (i === 0) await save('reverse-hover');
    await page.mouse.move(2, 2);
    await page.waitForTimeout(460);
    assert.ok(Math.abs((await opacity(light)) - 0.35) < 0.001);
  }
  await page.addStyleTag({
    content:
      '.card-frame{--foil-opacity-b:.11;--prism-cycle-duration:11s;--prism-sparkle-spacing:16px}',
  });
  await page.waitForTimeout(500);
  assert.equal(await opacity(lights.first()), 0.11);
  assert.equal(await opacity(lights.last()), 0.11);
  await lights.first().locator('..').hover();
  await page.waitForTimeout(500);
  assert.equal(await opacity(lights.first()), 0.5);
  assert.ok(
    await page
      .locator('.prism')
      .first()
      .evaluate(
        (n) =>
          getComputedStyle(n, '::before').animationDuration === '11s' &&
          getComputedStyle(n, '::after').backgroundSize.startsWith('16px'),
      ),
  );
  await save('fusion-variants');
  // Exercise the real hover zoom on both faces, including the return transition.
  await page.mouse.move(2, 2);
  await page.waitForTimeout(500);
  const resolution = (card) => card.locator('.card-face').evaluate(n => Number(getComputedStyle(n).zoom));
  for (const index of [1, 5]) {
    const card = page.locator('.card-frame').nth(index);
    await card.evaluate(n => {
      n.classList.add('hover-zoom');
      window.zoomEvents = [];
      for (const type of ['transitionrun', 'transitioncancel', 'transitionend']) {
        n.addEventListener(type, e => {
          if (e.target === n && e.propertyName === 'scale') window.zoomEvents.push(type);
        });
      }
    });
    if (index === 5) {
      assert.equal(await card.locator('.card-face > :last-child').evaluate(n => getComputedStyle(n).backdropFilter), 'none');
    }
    const before = await card.boundingBox();
    assert.equal(await resolution(card), 1);
    await card.hover({ position: { x: 45, y: 100 } });
    await page.mouse.move(before.x + 120, before.y + 105, { steps: 8 });
    await page.waitForTimeout(450);
    assert.equal(await resolution(card), 3);
    const projected = await card.boundingBox();
    assert.ok(Math.abs(projected.width / before.width - 1.6) < 0.05);
    const face = await card.locator('.card-face').boundingBox();
    for (const key of ['x', 'y', 'width', 'height']) {
      assert.ok(Math.abs(face[key] - projected[key]) < 0.1);
    }
    await page.mouse.move(2, 2);
    await page.waitForTimeout(100);
    assert.equal(await resolution(card), 3);
    await page.waitForTimeout(400);
    assert.equal(await resolution(card), 1);
    assert.deepEqual(await card.boundingBox(), before);
    assert.deepEqual(await page.evaluate(() => window.zoomEvents), [
      'transitionrun', 'transitionend', 'transitionrun', 'transitionend',
    ]);
  }
  await mount('?dense', true);
  await page.waitForTimeout(500);
  assert.equal(await page.locator('.card-frame:not(.detailed)').count(), 120);
  assert.equal(
    await page
      .locator('.card-frame:not(.detailed)')
      .evaluateAll((cards) => cards.flatMap((c) => c.getAnimations({ subtree: true })).length),
    0,
  );
  await page.evaluate(() => scrollTo(0, document.documentElement.scrollHeight));
  await page.waitForTimeout(500);
  assert.equal(await page.locator('.detailed[data-lit]').count(), 0);
  assert.equal(
    await page
      .locator('.detailed')
      .evaluateAll((cards) => cards.flatMap((c) => c.getAnimations({ subtree: true })).length),
    0,
  );
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await mount('', true);
  await lights.first().locator('..').hover();
  assert.equal(await opacity(lights.first()), 0.35);
  assert.equal(await page.evaluate(() => document.getAnimations().length), 0);
  // Sample the same location under a transparent, half-opaque and opaque test PNG.
  const pixels = [];
  for (const alpha of [0, 0.5, 1]) {
    const card = page.locator('.card-frame').nth(1);
    await card.locator('.portrait').evaluate(async (el, a) => {
      const canvas = document.createElement('canvas');
      canvas.width = canvas.height = 2;
      const ctx = canvas.getContext('2d');
      ctx.fillStyle = 'rgba(40,80,120,' + a + ')';
      ctx.fillRect(0, 0, 2, 2);
      const img = new Image();
      img.src = canvas.toDataURL();
      await img.decode();
      el.style.backgroundImage = 'url(' + img.src + ')';
    }, alpha);
    const png = (await card.screenshot()).toString('base64');
    pixels.push(
      await page.evaluate(async (data) => {
        const img = new Image();
        img.src = 'data:image/png;base64,' + data;
        await img.decode();
        const c = new OffscreenCanvas(img.width, img.height).getContext('2d');
        c.drawImage(img, 0, 0);
        return [c.getImageData(90, 95, 1, 1).data.slice(0, 3), c.getImageData(1, 95, 1, 1).data.slice(0, 3)].map(
          (v) => Array.from(v),
        );
      }, png),
    );
  }
  assert.deepEqual(pixels[2][0], [40, 80, 120]);
  for (let i = 0; i < 3; i++) assert.ok(Math.abs((pixels[0][0][i] + pixels[2][0][i]) / 2 - pixels[1][0][i]) < 3);
  assert.deepEqual(pixels[0][1], [250, 204, 21]);
  await page.setViewportSize({ width: 1250, height: 975 });
  const target = page.locator('section .target-card > button').first();
  const row = (id) => page.locator('section tr[data-instance-id="' + id + '"]');
  const choose = (id) => page.locator('dialog[open] tr[data-instance-id="' + id + '"]').click();
  const button = (name) => page.getByRole('button', { name, exact: true });
  const foil = button('Foil');
  const pieces = page.locator('.piece');
  const selectModel = async (i) => {
    await target.click();
    const models = page.locator('dialog[open] .card-frame');
    assert.equal(await models.count(), 2);
    await models.nth(i).click();
  };
  for (const [width, height] of [
    [1536, 763],
    [1366, 768],
    [1920, 1080],
    [1280, 480],
  ]) {
    await page.setViewportSize({ width, height });
    await mount('?model=1&instance=1&cost=20&long');
    await page.waitForSelector('.slots');
    await page.waitForTimeout(100);
    for (const cost of [20, 10, 5, 2, 1]) {
      if (cost !== 20) {
        await mount('?model=1&instance=1&long&cost=' + cost);
        await page.waitForSelector('.slots');
        await page.waitForTimeout(100);
      }
      await row(2).click();
      if (cost === 20)
        for (const id of [3, 4, 5, 6, 7, 8, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23])
          await row(id).click();
      const info = await page.evaluate(() => {
        const rect = (n) => n.getBoundingClientRect();
        const slots = [...document.querySelectorAll('.slots > div')].map(rect);
        const area = rect(document.querySelector('.slots'));
        const target = rect(document.querySelector('.target-card button'));
        const rows = [...new Set(slots.map((r) => r.y))].map((y) => slots.filter((s) => s.y === y));
        const list = document.querySelector('.inventory .custom-scrollbar');
        list.scrollTop = list.scrollHeight;
        return {
          count: slots.length,
          sizes: rows.map((r) => r.length),
          width: target.width,
          centered: rows.every((r) => Math.abs(r[0].left + r.at(-1).right - area.left - area.right) < 1),
          fits: slots.every(
            (s) => s.width <= target.width + 1 && s.top >= area.top - 1 && s.bottom <= area.bottom + 1,
          ),
          scroll: [
            document.documentElement.scrollWidth - innerWidth,
            document.documentElement.scrollHeight - innerHeight,
          ],
          last: rect(list.querySelector('tr:last-child')).bottom <= innerHeight + 1,
        };
      });
      console.log(width, height, cost, info);
      assert.equal(info.count, cost);
      assert.ok(info.sizes[0] - info.sizes.at(-1) <= 1 && info.centered && info.fits && info.last);
      assert.deepEqual(info.scroll, [0, 0]);
      if (width === 1536 && (cost === 20 || cost === 1)) {
        await page.locator('.inventory .custom-scrollbar').evaluate((n) => (n.scrollTop = 0));
        await save('fusion-' + cost);
        await foil.click();
        await page.mouse.move(2, 2);
        await page.waitForTimeout(500);
        await save('fusion-preview-' + cost);
      }
      if (cost === 20 && width === 1920) {
        const ids = await page.locator('.piece').count();
        await page.setViewportSize({ width: 1366, height: 768 });
        await page.waitForTimeout(150);
        assert.equal(await page.locator('.piece').count(), ids);
        assert.equal(await page.evaluate(() => document.documentElement.scrollHeight), 768);
        await page.setViewportSize({ width, height });
      }
    }
  }
  await mount();
  await page.waitForSelector('section:not([inert])');
  assert.equal(await page.locator('.slots').count(), 0);
  const initial = await target.boundingBox();
  await selectModel(0);
  await choose(1);
  assert.deepEqual(await target.boundingBox(), initial);
  for (const id of [2, 3, 4]) await row(id).click();
  assert.deepEqual(
    await page.locator('section tr').evaluateAll((rows) => rows.slice(-4).map((n) => n.dataset.instanceId)),
    ['2', '3', '4', '1'],
  );
  await pieces.nth(1).click();
  assert.equal(await pieces.count(), 3);
  await pieces.nth(1).click({ button: 'right' });
  assert.equal(await page.locator('.slots > div:nth-child(2) .piece').count(), 0);
  await row(7).click();
  assert.equal(await page.locator('.slots > div:nth-child(2) .panorama').count(), 1);
  await foil.click();
  await button('Prismatique').click();
  const bounds = await target.boundingBox();
  await page.mouse.move(bounds.x + 40, bounds.y + 45);
  await page.mouse.down();
  await page.mouse.move(bounds.x + 80, bounds.y + 60);
  await page.mouse.up();
  assert.equal(await button('Prismatique').getAttribute('aria-pressed'), 'true');
  await target.click();
  assert.equal(await page.locator('dialog[open]').count(), 0);
  await foil.click();
  await foil.click();
  assert.match(await page.locator('dialog[open]').innerText(), /Dont 1/);
  await button('Annuler').click();
  assert.equal(await foil.getAttribute('aria-pressed'), 'true');
  await row(7).click();
  assert.equal(await foil.getAttribute('aria-pressed'), 'false');
  await selectModel(0);
  await choose(2);
  assert.equal(await pieces.count(), 1);
  await selectModel(1);
  assert.equal(await pieces.count(), 0);
  assert.equal(await button('Full Art').count(), 0);
  await mount('?model=1&instance=7');
  await page.waitForSelector('dialog[open]');
  assert.equal(await pieces.count(), 0);
  await mount('?model=1');
  await choose(1);
  await page.setViewportSize({ width: 375, height: 800 });
  await page.evaluate(() => window.scrollTo(0, 0));
  await save('fusion-top');
  await row(2).click();
  await save('fusion-mobile');
  assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
  const cdp = await page.context().newCDPSession(page);
  async function drop(x, y) {
    await pieces.first().scrollIntoViewIfNeeded();
    const box = await pieces.first().boundingBox();
    const touch = (type, x, y) =>
      cdp.send('Input.dispatchTouchEvent', { type, touchPoints: type === 'touchEnd' ? [] : [{ x, y }] });
    await touch('touchStart', box.x + 25, box.y + 25);
    await page.waitForSelector('[aria-label="Retirer de la sélection"]');
    await touch('touchMove', x, y);
    await touch('touchEnd');
  }
  await drop(35, 400);
  assert.equal(await pieces.count(), 1);
  await drop(185, 748);
  assert.equal(await pieces.count(), 0);
  await mount('?model=1&instance=1');
  for (const id of [2, 3, 4]) await row(id).click();
  await page.evaluate(() => (window.conflict = true));
  async function confirm() {
    await foil.click();
    await foil.click();
    await button('Confirmer').click();
  }
  await confirm();
  await page.waitForSelector('[role=alert]');
  assert.equal(await pieces.count(), 2);
  await row(5).click();
  await confirm();
  await page.waitForSelector('.detail-card.foil');
  assert.equal(await resolution(page.locator('.detail-card.foil')), 3);
  assert.equal(
    await page.evaluate(() => window.router.currentRoute.value.fullPath),
    '/inazuma/collection/me?instance=1',
  );
  await save('fusion-result');
  assert.ok(await page.locator('.detail-layout').evaluate((n) => n.scrollWidth <= n.clientWidth));
  await button('Exporter').click();
  await page.waitForSelector('dialog[open] .active.foil');
  await page.keyboard.press('Escape');
  await button('Fusionner').click();
  await page.waitForSelector('section:not([inert]) .foil');
  assert.equal(await foil.isDisabled(), true);

  assert.equal(await page.evaluate(() => window.calls), 2);
  const builder = await page.evaluate(async () => {
    const api = await import('/src/modules/inazuma-tcg/services/lineupService.ts');
    const data = await api.inventory();
    return [data.models[0].isFullArt, data.copies.get(1).card.isFoil, data.copies.get(1).card.isFullArt];
  });
  assert.deepEqual(builder, [true, true, false]);
  await page.evaluate(() => window.router.push({ name: 'InazumaMyCollection' }));
  for (const width of [1366, 1536, 1920]) {
    await page.setViewportSize({ width, height: 768 });
    await page.waitForSelector('.player-grid .card-frame');
    await page.mouse.move(2, 2);
    await page.waitForTimeout(500);
    const metrics = await page.evaluate(() => {
      const r = (n) => n.getBoundingClientRect();
      const buttons = [...document.querySelectorAll('.collection-toolbar button')].map(r);
      const card = r(document.querySelector('.player-grid .card-frame'));
      return [buttons.map((b) => b.height), buttons.at(-1).x, card.x, card.width];
    });
    console.log('Collection', width, metrics);
    assert.equal(new Set(metrics[0]).size, 1);
    assert.equal(metrics[1], metrics[2]);
    assert.equal(metrics[3], { 1366: 143.75, 1536: 165, 1920: 173 }[width]);
    if (width === 1536) await save('collection-reprise');
  }
  await button('Fusion').click();
  await page.waitForSelector('section:not([inert])');
  assert.equal(await page.locator('.slots').count(), 0);
  await page.emulateMedia({ reducedMotion: 'no-preference' });
  await mount('?model=1&instance=1&lastFinish');
  for (const id of [2, 3, 4]) await row(id).click();
  await page.evaluate(() => (window.sale = true));
  await confirm();
  await page.waitForSelector('[role=alert]');
  assert.equal(await pieces.count(), 2);
  await row(5).click();
  await page.evaluate(() => {
    window.sale = false;
    window.offline = true;
  });
  await confirm();
  await page.waitForSelector('section[inert]');
  await page.evaluate(() => (window.offline = false));
  await button('Actualiser').click();
  await page.waitForSelector('.detail-card.foil.prism.panorama');
  assert.equal(await page.evaluate(() => window.calls), 2);
  await button('Retour aux exemplaires').click();
  await button('Fusionner').click();
  await page.waitForSelector('dialog[open] tr[aria-disabled=true]');
  // P16 shared component check: LineupEditor opens PlayerCardSelector + UserCardList + UserCardRow cleanly
  await page.evaluate(() => window.router.push({ name: 'InazumaLineupEditor', params: { id: 'new' } }));
  await page.waitForSelector('input');
  assert.deepEqual(errors, []);
  console.log('Fusion browser checks passed');
} finally {
  await browser.close();
  await server.close();
}
