// Reprise 10A · Parcours V · Vente aux enchères intégrée continue.
// Départ de /inazuma/home pour A (vendeur), B (acheteur) et C (témoin neutre).
// Publication par l'interface par A (identifié), découverte et enchère directe anonyme >= réserve par B,
// clôture automatique par échéance + 2e passage idempotent, vérifications SQL, avis, confidentialité C,
// 375 px (entrée Marché, confirmation, collection) et collections finales A et B.
import assert from 'node:assert/strict';
import { assertNoNestedLeaks, assertNoticeAckFlow, startContinuousBench } from './continuousHarness.mjs';

const bench = await startContinuousBench('V');
const sessions = [];
const strictHome375 = process.env.MARKET_10A_STRICT_HOME_375 !== '0';

try {
  // T0: Baseline SQL before any UI action (0 ads, 0 bids, 0 sales)
  const sqlT0 = await bench.sqlSnapshot('V_T0_BEFORE_ENGAGEMENT');
  assert.equal(sqlT0.ad.length, 0);
  assert.equal(sqlT0.bid.length, 0);
  assert.equal(sqlT0.auction_sale.length, 0);

  // Open 3 isolated Chromium sessions on /inazuma/home
  const sessA = await bench.createSession('A');
  const sessB = await bench.createSession('B');
  const sessC = await bench.createSession('C');
  sessions.push(sessA, sessB, sessC);

  // Measure Home -> Marché target on desktop (1440x900) and mobile (375x812) + keyboard focus test!
  const homeDesktopMeasure = await bench.measureHomeMarketTarget(sessA.page);
  await bench.captureView(sessA.page, 'V01-home-A', {
    step: 'V1', session: 'A', proof: 'Accueil avant clic Marché (bureau)',
  }, { width: 1440, height: 900 });

  await sessA.page.setViewportSize({ width: 375, height: 812 });
  await sessA.page.waitForTimeout(150);
  const homeMobileMeasure = await bench.measureHomeMarketTarget(sessA.page);
  // Keyboard focus check on home-market-button at 375 px
  await sessA.page.locator('[data-testid="home-market-button"]').focus();
  const focusCheckHome375 = await sessA.page.evaluate(() => {
    const el = document.activeElement;
    return {
      activeTestId: el?.getAttribute('data-testid') || null,
      outlineStyle: el ? getComputedStyle(el).outlineStyle : null,
    };
  });
  await bench.captureView(sessA.page, 'V01-home-A', {
    step: 'V1', session: 'A', proof: 'Accueil cible Marché à 375 px (mesure accessibilité + focus)',
  }, { width: 375, height: 812 });
  await sessA.page.setViewportSize({ width: 1440, height: 900 });
  await sessA.page.waitForTimeout(100);

  bench.recordStep('V1.0', 'A', 'Mesure cible Marché sur /inazuma/home (1440 px et 375 px)',
    'Cible lisible sans collision bordure et focus visible',
    { desktop: homeDesktopMeasure, mobile375: homeMobileMeasure, focusCheckHome375 });

  if (strictHome375) {
    assert.ok(homeMobileMeasure.button.width >= 120, `Home Marché button too narrow at 375px: ${homeMobileMeasure.button.width}px`);
    assert.ok(homeMobileMeasure.button.height >= 44, `Home Marché button too short at 375px: ${homeMobileMeasure.button.height}px`);
    assert.ok(!homeMobileMeasure.title.clipsOrTouchesBorder, `Home Marché text clips/touches border at 375px: ${JSON.stringify(homeMobileMeasure.title)}`);
  }

  // V1: A clicks Marché from Home -> visits ALL 5 tabs (Marché, Mes annonces, Mes offres, Favoris, Publier)
  await sessA.page.locator('[data-testid="home-market-button"]').click();
  await sessA.page.waitForURL('**/inazuma/market');
  await sessA.page.locator('[data-testid="market-balance"]').waitFor({ state: 'visible' });
  const initBalA = (await sessA.page.locator('[data-testid="market-balance"]').textContent())?.trim();
  assert.ok(initBalA.includes('5') && initBalA.includes('000'), `Unexpected A balance: ${initBalA}`);

  const visitedTabsA = [];
  for (const tabId of ['MARKET', 'MY_ADS', 'MY_OFFERS', 'FAVORITES', 'PUBLISH']) {
    await sessA.page.locator(`[data-testid="tab-${tabId}"]`).click();
    await sessA.page.waitForTimeout(150);
    const selected = await sessA.page.locator(`[data-testid="tab-${tabId}"]`).getAttribute('aria-selected');
    assert.equal(selected, 'true', `Tab ${tabId} should be selected`);
    visitedTabsA.push(tabId);
  }
  bench.recordStep('V1.1', 'A', 'Navigation depuis accueil puis ouverture réelle des 5 onglets',
    '5 onglets ouverts avec aria-selected=true et solde 5 000',
    { visitedTabsA, balanceText: initBalA });

  // V1.2: In Publier une annonce, A chooses Enchère, picks card 100 (model 101, auto-selected single copy),
  // enters starting=100, reserve=200, keeps duration 00:30, keeps identified (anonymous=false), confirms!
  await sessA.page.getByRole('button', { name: 'Enchère' }).click();
  await sessA.page.getByRole('button', { name: '＋ Carte' }).click();
  const pickerDialog = sessA.page.locator('dialog[open][aria-label="Choisir un modèle"]');
  await pickerDialog.waitFor({ state: 'visible' });
  await pickerDialog.locator('button:has-text("Gardien")').first().click();
  await sessA.page.locator('[data-selected-card-id="100"]').waitFor({ state: 'visible' });

  await sessA.page.getByLabel('Prix de départ', { exact: true }).fill('100');
  await sessA.page.getByLabel('Prix de réserve', { exact: true }).fill('200');
  const anonCheckboxPub = sessA.page.getByLabel('Publier anonymement');
  assert.equal(await anonCheckboxPub.isChecked(), false, 'First use anonymity checkbox must default to unchecked');

  const pubBtn = sessA.page.getByRole('button', { name: 'Publier', exact: true });
  await pubBtn.click();
  await sessA.page.locator('[data-testid="confirm-dialog-confirm"]').waitFor({ state: 'visible' });

  // Capture confirmation dialog at both 1440px and 375px!
  await bench.captureView(sessA.page, 'V02-publish-confirm-A', {
    step: 'V1', session: 'A', proof: 'Confirmation publication enchère (bureau)',
  }, { width: 1440, height: 900 });
  const confirmOverflow375 = await bench.captureView(sessA.page, 'V02-publish-confirm-A', {
    step: 'V1', session: 'A', proof: 'Confirmation publication enchère (375 px)',
  }, { width: 375, height: 812 });
  assert.ok(confirmOverflow375.dialogOverflow <= 2, `Publish confirm dialog overflow at 375px: ${JSON.stringify(confirmOverflow375)}`);

  const postPubBefore = bench.httpLog.filter((c) => c.session === 'A' && c.method === 'POST' && c.path === '/api/inazuma/market/auctions').length;
  await sessA.page.locator('[data-testid="confirm-dialog-confirm"]').click();

  // After publish -> switches to MY_ADS and displays the newly created auction card!
  await sessA.page.locator('[data-testid="tab-MY_ADS"][aria-selected="true"]').waitFor({ state: 'visible' });
  const myAdCard = sessA.page.locator('[data-ad-id]').first();
  await myAdCard.waitFor({ state: 'visible' });
  const publishedAdId = await myAdCard.getAttribute('data-ad-id');
  assert.ok(publishedAdId && /^\d+$/.test(publishedAdId), `Expected numeric published adId, got ${publishedAdId}`);

  const postPubCalls = bench.httpLog.filter((c) => c.session === 'A' && c.method === 'POST' && c.path === '/api/inazuma/market/auctions');
  assert.equal(postPubCalls.length - postPubBefore, 1, 'Exactly ONE auction publish POST expected');
  assert.equal(postPubCalls.at(-1).status, 200);

  const sqlT1 = await bench.sqlSnapshot('V_T1_AFTER_PUBLISH');
  assert.equal(sqlT1.ad.length, 1);
  assert.equal(String(sqlT1.ad[0].id), publishedAdId);
  assert.equal(sqlT1.ad[0].is_anonymous, false);
  assert.equal(sqlT1.to_sell.length, 1);
  assert.equal(sqlT1.to_sell[0].user_card_id, 100);
  assert.equal(sqlT1.user_card.find((u) => u.id === 100).is_locked, true);
  assert.equal(sqlT1.lineup.find((l) => l.id === 5).is_valid, true);

  await bench.captureView(sessA.page, 'V03-my-ads-after-publish-A', {
    step: 'V1', session: 'A', proof: `Mes annonces après publication enchère #${publishedAdId}`,
  }, { width: 1440, height: 900 });

  bench.recordStep('V1.2', 'A', `Publication enchère carte #100 (100/200, identifiée) -> annonce #${publishedAdId}`,
    '1 POST 200, carte 100 verrouillée, présente dans Mes annonces',
    { publishedAdId, httpStatus: postPubCalls.at(-1).status, sqlCard100Locked: true });

  // V2: B and C navigate from /inazuma/home -> Marché and find the EXACT same publishedAdId!
  await sessB.page.locator('[data-testid="home-market-button"]').click();
  await sessB.page.waitForURL('**/inazuma/market');
  await sessB.page.locator(`[data-ad-id="${publishedAdId}"]`).waitFor({ state: 'visible' });

  await sessC.page.locator('[data-testid="home-market-button"]').click();
  await sessC.page.waitForURL('**/inazuma/market');
  await sessC.page.locator(`[data-ad-id="${publishedAdId}"]`).waitFor({ state: 'visible' });

  // C opens the detail to check confidentiality BEFORE bid (public sellerName="Alpha", NO reservePrice/autoReject/UUIDs)
  await sessC.page.locator(`[data-ad-id="${publishedAdId}"]`).click();
  await sessC.page.locator('[data-testid="auction-detail-content"]').waitFor({ state: 'visible' });
  const cDetailCall1 = bench.httpLog.filter((c) => c.session === 'C' && c.path === `/api/inazuma/market/auctions/${publishedAdId}`).at(-1);
  assert.ok(cDetailCall1 && cDetailCall1.status === 200);
  assert.equal(cDetailCall1.responseBody.sellerName, 'Alpha');
  assert.equal(cDetailCall1.responseBody.reserveReached, false);
  assert.equal(cDetailCall1.responseBody.reservePrice, undefined);
  assert.equal(cDetailCall1.responseBody.autoReject, undefined);
  assertNoNestedLeaks(cDetailCall1.responseBody, [bench.idA, bench.idB, bench.idC, 'reservePrice', 'autoReject', 'resaleCooldownHours'], 'C auction detail before bid');

  // Verify failed-input guard on C: entering amount > C balance (999999) disables submit and sends ZERO mutation requests
  const cBidPostsBefore = bench.httpLog.filter((c) => c.session === 'C' && c.method === 'POST').length;
  await sessC.page.locator('[data-testid="bid-amount-input"]').fill('999999');
  assert.equal(await sessC.page.locator('[data-testid="bid-submit-btn"]').isDisabled(), true, 'C bid > balance must disable submit');
  assert.equal(bench.httpLog.filter((c) => c.session === 'C' && c.method === 'POST').length, cBidPostsBefore);
  await sessC.page.locator('[data-testid="close-detail"]').click();
  await sessC.page.locator('[data-testid="market-detail-modal"]').waitFor({ state: 'hidden' });

  // B favorites the ad on Market grid, checks Favoris tab, then opens detail from Market/Favoris
  await sessB.page.locator(`[data-ad-id="${publishedAdId}"] [data-testid="favorite-toggle"]`).click();
  await sessB.page.locator(`[data-ad-id="${publishedAdId}"] [data-testid="favorite-toggle"][aria-pressed="true"]`).waitFor({ state: 'visible' });
  await sessB.page.locator('[data-testid="tab-FAVORITES"]').click();
  await sessB.page.locator(`[data-ad-id="${publishedAdId}"]`).waitFor({ state: 'visible' });
  await sessB.page.locator('[data-testid="tab-MARKET"]').click();
  await sessB.page.locator(`[data-ad-id="${publishedAdId}"]`).waitFor({ state: 'visible' });

  // B opens detail of publishedAdId
  await sessB.page.locator(`[data-ad-id="${publishedAdId}"]`).click();
  await sessB.page.locator('[data-testid="auction-detail-content"]').waitFor({ state: 'visible' });
  const bDetailBeforeBid = bench.httpLog.filter((c) => c.session === 'B' && c.path === `/api/inazuma/market/auctions/${publishedAdId}`).at(-1);
  assert.equal(bDetailBeforeBid.responseBody.reservePrice, undefined);
  assert.equal(bDetailBeforeBid.responseBody.reserveReached, false);
  assert.equal(bDetailBeforeBid.responseBody.sellerName, 'Alpha');

  // Check failed-input guard on B: entering 50 (< starting 100) disables submit with 0 mutations
  await sessB.page.locator('[data-testid="bid-amount-input"]').fill('50');
  assert.equal(await sessB.page.locator('[data-testid="bid-submit-btn"]').isDisabled(), true, 'Bid below minimum must disable submit');

  // B checks "Publier anonymement" (anonymous participation!) and bids 250 (>= reserve 200) directly WITHOUT confirmation dialog!
  await sessB.page.locator('[data-testid="bid-anonymous-checkbox"]').check();
  await sessB.page.locator('[data-testid="bid-amount-input"]').fill('250');
  assert.equal(await sessB.page.locator('[data-testid="bid-submit-btn"]').isDisabled(), false);

  const bBidCallsBefore = bench.httpLog.filter((c) => c.session === 'B' && c.path === `/api/inazuma/market/auctions/${publishedAdId}/bids`).length;
  await sessB.page.locator('[data-testid="bid-submit-btn"]').click();

  // Verify NO confirmation dialog opened!
  assert.equal(await sessB.page.locator('dialog[open]').count(), 0, 'Auction bid must NOT open a confirmation dialog');

  // Wait for B's UI to reflect bid 250, reserveReached, yellow leading price, anonymous mine bubble
  await sessB.page.locator('[data-testid="detail-main-price"]:has-text("250")').waitFor({ state: 'visible' });
  await sessB.page.locator('[data-testid="detail-reserve-status"]:has-text("atteint")').waitFor({ state: 'visible' });
  const bBidCallsAfter = bench.httpLog.filter((c) => c.session === 'B' && c.path === `/api/inazuma/market/auctions/${publishedAdId}/bids`);
  assert.equal(bBidCallsAfter.length - bBidCallsBefore, 1, 'Exactly ONE bid POST expected');
  assert.equal(bBidCallsAfter.at(-1).status, 200);
  // Self-outbid disabled
  assert.equal(await sessB.page.locator('[data-testid="bid-submit-btn"]').isDisabled(), true, 'Leading bidder cannot self-outbid');
  // Anonymous bubble for B: no "Beta" or "Anonyme" text
  const bBubbleText = (await sessB.page.locator('[data-testid="bid-bubble-mine"]').first().textContent()) || '';
  assert.ok(!bBubbleText.includes('Beta') && !bBubbleText.includes('Anonyme'), `Anonymous bubble leaked name: ${bBubbleText}`);

  // Check technique progression containers do NOT escape their rounded card box!
  const techOverflowCheck = await sessB.page.evaluate(() => {
    const panel = document.querySelector('[data-testid="auction-techniques-panel"]');
    if (!panel) return null;
    const pr = panel.getBoundingClientRect();
    const bars = Array.from(panel.querySelectorAll('.technique-mastery-display')).map((el) => {
      const r = el.getBoundingClientRect();
      const parent = el.parentElement.getBoundingClientRect();
      return {
        parentOverflowRightPx: Math.round(parent.right - pr.right),
        barRightWithinPanel: r.right <= pr.right + 2 || getComputedStyle(el.parentElement).overflowX === 'auto',
      };
    });
    return { panelRight: Math.round(pr.right), bars };
  });
  assert.ok(techOverflowCheck && techOverflowCheck.bars.every((b) => b.parentOverflowRightPx <= 2 && b.barRightWithinPanel),
    `Technique progression escaped container: ${JSON.stringify(techOverflowCheck)}`);

  await bench.captureView(sessB.page, 'V04-bid-leading-B', {
    step: 'V2', session: 'B', proof: `Enchère directe anonyme 250 >= réserve sur #${publishedAdId} (B mène)`,
  }, { width: 1440, height: 900 });

  // B closes detail -> checks balance 9 750 (250) and MY_OFFERS tab!
  await sessB.page.locator('[data-testid="close-detail"]').click();
  await sessB.page.locator('[data-testid="market-detail-modal"]').waitFor({ state: 'hidden' });
  await sessB.page.locator('[data-testid="market-balance"]:has-text("250")').waitFor({ state: 'visible' });
  const bBalanceAfterBid = (await sessB.page.locator('[data-testid="market-balance"]').textContent())?.trim();
  await sessB.page.locator('[data-testid="tab-MY_OFFERS"]').click();
  await sessB.page.locator(`[data-ad-id="${publishedAdId}"] [data-testid="ad-price"]:has-text("250")`).waitFor({ state: 'visible' });

  // Spontaneous propagation window on A (NO forced syncMarket/reload/Actualiser!):
  // A's MY_ADS card already updated via SSE to 250! Now A opens detail to verify seller view & privacy of B!
  await sessA.page.locator(`[data-ad-id="${publishedAdId}"] [data-testid="ad-price"]:has-text("250")`).waitFor({ state: 'visible', timeout: 8000 });
  await sessA.page.locator(`[data-ad-id="${publishedAdId}"]`).click();
  await sessA.page.locator('[data-testid="detail-main-price"]:has-text("250")').waitFor({ state: 'visible' });
  await sessA.page.locator('[data-testid="detail-seller-reserve"]:has-text("200")').waitFor({ state: 'visible' });
  const aDetailAfterBid = bench.httpLog.filter((c) => c.session === 'A' && c.path === `/api/inazuma/market/auctions/${publishedAdId}`).at(-1);
  assert.equal(aDetailAfterBid.responseBody.reservePrice, '200');
  assert.equal(aDetailAfterBid.responseBody.reserveReached, true);
  assert.equal(aDetailAfterBid.responseBody.canCancel, false);
  assertNoNestedLeaks(aDetailAfterBid.responseBody.bids, ['Beta', 'Anonyme', bench.idB], 'A seller view of anonymous B bid');
  const aBubbleOtherText = (await sessA.page.locator('[data-testid="bid-bubble-other"]').first().textContent()) || '';
  assert.ok(!aBubbleOtherText.includes('Beta') && !aBubbleOtherText.includes('Anonyme'), `Seller DOM leaked anonymous bidder: ${aBubbleOtherText}`);

  await bench.captureView(sessA.page, 'V05-seller-detail-after-bid-A', {
    step: 'V2', session: 'A', proof: `Vue vendeur #${publishedAdId} : prix 250, réserve confidentielle 200 atteinte, enchère anonyme sans pseudo`,
  }, { width: 1440, height: 900 });
  await sessA.page.locator('[data-testid="close-detail"]').click();

  // Check C's spontaneous public price update (legitimate public update, zero confidential fields!)
  await sessC.page.locator(`[data-ad-id="${publishedAdId}"] [data-testid="ad-price"]:has-text("250")`).waitFor({ state: 'visible', timeout: 8000 });
  await sessC.page.locator(`[data-ad-id="${publishedAdId}"]`).click();
  await sessC.page.locator('[data-testid="detail-main-price"]:has-text("250")').waitFor({ state: 'visible' });
  const cDetailAfterBid = bench.httpLog.filter((c) => c.session === 'C' && c.path === `/api/inazuma/market/auctions/${publishedAdId}`).at(-1);
  assertNoNestedLeaks(cDetailAfterBid.responseBody, ['Beta', 'Anonyme', bench.idA, bench.idB, bench.idC, 'reservePrice', 'autoReject'], 'C detail after anonymous bid');
  await sessC.page.locator('[data-testid="close-detail"]').click();

  const sqlT2 = await bench.sqlSnapshot('V_T2_AFTER_BID');
  assert.equal(sqlT2.ad_auction[0].current_price, 250);
  assert.equal(sqlT2.bid.length, 1);
  assert.equal(sqlT2.bid[0].bidder, 'B');
  assert.equal(sqlT2.bid[0].amount, 250);
  assert.equal(sqlT2.bid[0].is_anonymous, true);
  assert.equal(sqlT2.user_data.find((u) => u.account === 'B').locked_gold, 250);
  assert.equal(sqlT2.user_data.find((u) => u.account === 'A').locked_gold, 0);
  assert.equal(sqlT2.user_data.find((u) => u.account === 'C').locked_gold, 0);

  bench.recordStep('V2', 'B/A/C', `Enchère directe anonyme 250 de B sur #${publishedAdId}`,
    '0 dialogue confirmation, B=9 750 (250), Mes offres OK, réserve confidentielle non divulguée, pseudo B masqué',
    { bBalanceAfterBid, sqlBidAmount: 250, sqlLockedB: 250 });

  // V3: Advance server clock to end_at (+1800s) and run deadlines.sweep() — spontaneous settlement via SSE!
  const sweep1 = await bench.advanceClock(1800, true);
  // Use immutable test_notice_audit (captured atomically at INSERT inside settlement tx) to avoid any
  // race between first SQL read and fast spontaneous browser ACK!
  const postSweep1Audit = sweep1.noticesAudit || [];
  assert.equal(postSweep1Audit.length, 2, `Expected 2 created notices in audit (A SOLD + B WON), got ${JSON.stringify(postSweep1Audit)}`);
  const expectedNoticeIdA = String(postSweep1Audit.find((n) => n.recipient === 'A')?.id || '');
  const expectedNoticeIdB = String(postSweep1Audit.find((n) => n.recipient === 'B')?.id || '');
  assert.ok(expectedNoticeIdA && expectedNoticeIdB && expectedNoticeIdA !== expectedNoticeIdB,
    `Expected distinct notice IDs for A and B: ${JSON.stringify(postSweep1Audit)}`);

  // Observe spontaneous SSE settlement on A & B (balances update, ad disappears, toasts appear & ack!)
  await sessA.page.locator('[data-testid="market-balance"]:has-text("5")').filter({ hasText: '250' }).waitFor({ state: 'visible', timeout: 10000 });
  await sessB.page.locator('[data-testid="market-balance"]:has-text("9")').filter({ hasText: '750' }).waitFor({ state: 'visible', timeout: 10000 });
  // Ensure B's balance no longer shows locked "(250)"!
  const bBalFinal = (await sessB.page.locator('[data-testid="market-balance"]').textContent())?.trim();
  const aBalFinal = (await sessA.page.locator('[data-testid="market-balance"]').textContent())?.trim();
  assert.ok(!bBalFinal.includes('(250)'), `B reservation must be released: ${bBalFinal}`);
  // Wait for matching notice ACK HTTP 200 ok:true for the exact notice IDs of A and B (no forced refresh!)
  const ackDeadline = Date.now() + (process.env.MARKET_10B_FAULT_ACK ? 2500 : 8000);
  while (Date.now() < ackDeadline) {
    const aAck = bench.httpLog.some((c) => c.session === 'A' && c.path === '/api/inazuma/market/notices/ack' && c.status === 200 && c.responseBody?.ok === true && c.requestBody?.ids?.map(String).includes(expectedNoticeIdA));
    const bAck = bench.httpLog.some((c) => c.session === 'B' && c.path === '/api/inazuma/market/notices/ack' && c.status === 200 && c.responseBody?.ok === true && c.requestBody?.ids?.map(String).includes(expectedNoticeIdB));
    if (aAck && bAck) break;
    await sessA.page.waitForTimeout(100);
  }

  await bench.captureView(sessA.page, 'V06-settled-market-A', {
    step: 'V3', session: 'A', proof: 'Marché A après clôture : solde 5 250, annonce disparue, avis',
  }, { width: 1440, height: 900 });
  await bench.captureView(sessB.page, 'V06-settled-market-B', {
    step: 'V3', session: 'B', proof: 'Marché B après clôture : solde 9 750 sans immobilisation, avis',
  }, { width: 1440, height: 900 });

  // Second execution of deadlines.sweep() at +1805s -> PROVE ZERO DOUBLE EFFECT!
  const sweep2 = await bench.advanceClock(1805, true);
  const sqlT3 = await bench.sqlSnapshot('V_T3_AFTER_SETTLEMENT_AND_SECOND_SWEEP');

  // B1 explicit final assertion: exact type & ID read, matching 200 ok:true ACK, SQL disappearance, 0 private notice/SSE for C!
  const ackProofV = assertNoticeAckFlow({
    httpLog: bench.httpLog,
    sseLog: bench.sseLog,
    createdNotices: sqlT3.test_notice_audit || postSweep1Audit,
    finalSqlNotices: sqlT3.market_notification || [],
    expectedByActor: {
      A: { type: 'AUCTION_SOLD', typeId: 2, amount: '250' },
      B: { type: 'AUCTION_WON', typeId: 1, amount: '250' },
    },
    forbiddenActors: ['C'],
  });
  const aNoticesCalls = bench.httpLog.filter((c) => c.session === 'A' && c.path.startsWith('/api/inazuma/market/notices') && c.method === 'GET');
  const bNoticesCalls = bench.httpLog.filter((c) => c.session === 'B' && c.path.startsWith('/api/inazuma/market/notices') && c.method === 'GET');
  assert.equal(sqlT3.ad.length, 0);
  assert.equal(sqlT3.auction_sale.length, 1);
  assert.equal(sqlT3.auction_sale[0].price, 250);
  assert.equal(sqlT3.auction_sale[0].player_card_id, 101);
  assert.equal(sqlT3.user_data.find((u) => u.account === 'A').gold, 5250);
  assert.equal(sqlT3.user_data.find((u) => u.account === 'A').locked_gold, 0);
  assert.equal(sqlT3.user_data.find((u) => u.account === 'B').gold, 9750);
  assert.equal(sqlT3.user_data.find((u) => u.account === 'B').locked_gold, 0);
  assert.equal(sqlT3.user_data.find((u) => u.account === 'C').gold, 7500);
  assert.equal(sqlT3.user_data.find((u) => u.account === 'C').locked_gold, 0);
  const card100Final = sqlT3.user_card.find((u) => u.id === 100);
  assert.equal(card100Final.owner, 'B');
  assert.equal(card100Final.is_locked, false);
  assert.equal(card100Final.is_favorite, false);
  assert.equal(card100Final.matches_played, 7);
  assert.ok(card100Final.sale_available_at, '72h cooldown must be set on acquired card 100');
  assert.equal(sqlT3.lineup.find((l) => l.id === 5).is_valid, false);
  assert.equal(sqlT3.lineup_player.filter((lp) => lp.lineup_id === 5).length, 0);
  assert.equal(sqlT3.lineup.find((l) => l.id === 6).is_valid, true);

  bench.recordStep('V3', 'SERVER/A/B/C', 'Clôture à +1800s puis second passage à +1805s',
    '1 seul transfert, 1 auction_sale sans PII, A=5250/0, B=9750/0, C=7500/0, 2 avis créés (0 pour C), lineup 5 invalidée',
    {
      sweep1Time: sweep1.serverTime,
      sweep2Time: sweep2.serverTime,
      postSweep1Audit,
      ackProofV,
      aBalFinal,
      bBalFinal,
      aNoticesFetched: aNoticesCalls.length,
      bNoticesFetched: bNoticesCalls.length,
      cPrivateSseCount: ackProofV.forbidden.C.privateSseCount,
    });

  // V4: A and B open their Collection via UI (Market -> BackButton -> Home -> Vestiaire)
  // A -> Home -> Collection
  await sessA.page.locator('button[aria-label="Retour à l’accueil"]').click();
  await sessA.page.waitForURL('**/inazuma/home');
  await sessA.page.locator('.locker-navigation').click();
  await sessA.page.waitForURL('**/inazuma/collection/me');
  await sessA.page.locator('.player-grid').first().waitFor({ state: 'visible' });
  await sessA.page.waitForTimeout(300);

  const aAppearances = bench.httpLog.filter((c) => c.session === 'A' && c.path === '/api/inazuma/users/{A}/cards/players/appearances').at(-1);
  assert.ok(aAppearances && aAppearances.status === 200);
  const aCardIds = aAppearances.responseBody.map((x) => String(x.id));
  assert.ok(!aCardIds.includes('100'), `Seller A collection must NOT include sold card 100: ${JSON.stringify(aCardIds)}`);
  assert.ok(aCardIds.includes('101'), `Seller A collection must keep card 101: ${JSON.stringify(aCardIds)}`);

  await bench.captureView(sessA.page, 'V07-collection-final-A', {
    step: 'V4', session: 'A', proof: 'Collection finale A : perte de Gardien Legendaire (carte #100), conservation #101',
  }, { width: 1440, height: 900 });
  await bench.captureView(sessA.page, 'V07-collection-final-A', {
    step: 'V4', session: 'A', proof: 'Collection finale A (375 px)',
  }, { width: 375, height: 812 });

  // B -> Home -> Collection -> open model 101 detail -> inspect acquired exemplar #100 and its 2 techniques!
  await sessB.page.locator('button[aria-label="Retour à l’accueil"]').click();
  await sessB.page.waitForURL('**/inazuma/home');
  await sessB.page.locator('.locker-navigation').click();
  await sessB.page.waitForURL('**/inazuma/collection/me');
  await sessB.page.locator('.player-grid').first().waitFor({ state: 'visible' });
  await sessB.page.waitForTimeout(300);

  const bAppearances = bench.httpLog.filter((c) => c.session === 'B' && c.path === '/api/inazuma/users/{B}/cards/players/appearances').at(-1);
  assert.ok(bAppearances && bAppearances.status === 200);
  const bCardIds = bAppearances.responseBody.map((x) => String(x.id));
  assert.ok(bCardIds.includes('100'), `Buyer B collection MUST include acquired card 100: ${JSON.stringify(bCardIds)}`);
  assert.ok(bCardIds.includes('140'), `Buyer B collection must keep card 140: ${JSON.stringify(bCardIds)}`);

  await bench.captureView(sessB.page, 'V08-collection-final-B', {
    step: 'V4', session: 'B', proof: 'Collection finale B : acquisition de Gardien Legendaire (carte #100)',
  }, { width: 1440, height: 900 });
  await bench.captureView(sessB.page, 'V08-collection-final-B', {
    step: 'V4', session: 'B', proof: 'Collection finale B (375 px)',
  }, { width: 375, height: 812 });

  // Click acquired model 101 in B's Collection to inspect the exact copy #100 and its learnt techniques!
  await sessB.page.locator('.player-grid >> text=Gardien').first().click();
  await sessB.page.locator('.detail-layout').waitFor({ state: 'visible' });
  const bModel101Copies = bench.httpLog.filter((c) => c.session === 'B' && c.path === '/api/inazuma/users/{B}/players/cards/101').at(-1);
  assert.ok(bModel101Copies && bModel101Copies.status === 200);
  assert.equal(bModel101Copies.responseBody.length, 1);
  assert.equal(String(bModel101Copies.responseBody[0].id), '100');
  assert.equal(bModel101Copies.responseBody[0].techniquesLearnt.length, 2);

  await bench.captureView(sessB.page, 'V09-collection-detail-copy100-B', {
    step: 'V4', session: 'B', proof: 'Fiche collection B confirmant exemplaire #100 (cosmétiques + 2 apprentissages)',
  }, { width: 1440, height: 900 });

  // C -> Home -> Collection to verify neutral witness stock unchanged!
  await sessC.page.locator('button[aria-label="Retour à l’accueil"]').click();
  await sessC.page.waitForURL('**/inazuma/home');
  await sessC.page.locator('.locker-navigation').click();
  await sessC.page.waitForURL('**/inazuma/collection/me');
  await sessC.page.locator('.player-grid').first().waitFor({ state: 'visible' });
  const cAppearances = bench.httpLog.filter((c) => c.session === 'C' && c.path === '/api/inazuma/users/{C}/cards/players/appearances').at(-1);
  assert.deepEqual(cAppearances.responseBody.map((x) => String(x.id)), ['30']);

  bench.recordStep('V4', 'A/B/C', 'Ouverture des collections finales par l’interface',
    'A perd #100 (garde #101), B acquiert #100 avec 2 techniques (garde #140), C conserve #30',
    { aCardIds, bCardIds, bModel101CopyIds: bModel101Copies.responseBody.map((x) => x.id), cCardIds: ['30'] });

  assert.equal(bench.pageErrors.length, 0, `Unexpected page errors: ${JSON.stringify(bench.pageErrors)}`);
  assert.equal(bench.consoleErrors.length, 0, `Unexpected console errors: ${JSON.stringify(bench.consoleErrors)}`);
  assert.equal(bench.failedRequests.length, 0, `Unexpected failed requests: ${JSON.stringify(bench.failedRequests)}`);

  await bench.saveArtifacts({
    verdict: 'OK',
    publishedAdId,
    exemplarId: 100,
    homeDesktopMeasure,
    homeMobileMeasure,
    focusCheckHome375,
    confirmOverflow375,
  });

  console.log(`10A_V_PUBLISHED_AD_ID=${publishedAdId}`);
  console.log('10A_V_CONTINUOUS_AUCTION_OK');
} finally {
  await bench.closeAll(sessions);
}
