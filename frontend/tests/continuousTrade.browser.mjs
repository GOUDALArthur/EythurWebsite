// Reprise 10A · Parcours E · Échange intégré continu.
// Départ de /inazuma/home pour A (vendeur), B (offrant) et C (témoin neutre).
// Publication par l'interface d'un lot de 2 cartes (#100, #101) par A (anonyme),
// découverte par B, proposition de lot de 2 cartes (#140 en délai + #141, identifiée) avec confirmation,
// examen par A -> validation directe sans confirmation (verrouillage #140/#141) ->
// acceptation explicite avec confirmation côte à côte -> transfert bidirectionnel, avis,
// soldes inchangés, 0 auction_sale, témoin C intact, 375 px et collections finales A et B.
import assert from 'node:assert/strict';
import { assertNoNestedLeaks, assertNoticeAckFlow, startContinuousBench } from './continuousHarness.mjs';

const bench = await startContinuousBench('E');
const sessions = [];

try {
  // T0: Baseline SQL before any UI action (0 ads, 0 offers, 0 sales)
  const sqlT0 = await bench.sqlSnapshot('E_T0_BEFORE_ENGAGEMENT');
  assert.equal(sqlT0.ad.length, 0);
  assert.equal(sqlT0.trade_offer.length, 0);
  assert.equal(sqlT0.auction_sale.length, 0);

  // Open 3 isolated Chromium sessions on /inazuma/home
  const sessA = await bench.createSession('A');
  const sessB = await bench.createSession('B');
  const sessC = await bench.createSession('C');
  sessions.push(sessA, sessB, sessC);

  // E1.1: A clicks Marché from /inazuma/home -> opens Publier une annonce -> chooses Échange
  await sessA.page.locator('[data-testid="home-market-button"]').click();
  await sessA.page.waitForURL('**/inazuma/market');
  await sessA.page.locator('[data-testid="market-balance"]').waitFor({ state: 'visible' });
  await sessA.page.locator('[data-testid="tab-PUBLISH"]').click();
  await sessA.page.getByRole('button', { name: 'Échange' }).click();

  // Select 2 distinct exemplars: card #100 (model 101) and card #101 (model 102)
  await sessA.page.getByRole('button', { name: '＋ Carte' }).click();
  const pickerA = sessA.page.locator('dialog[open][aria-label="Choisir un modèle"]');
  await pickerA.waitFor({ state: 'visible' });
  await pickerA.locator('button:has-text("Gardien")').first().click();
  await sessA.page.locator('[data-selected-card-id="100"]').waitFor({ state: 'visible' });

  await sessA.page.getByRole('button', { name: '＋ Carte' }).click();
  await pickerA.waitFor({ state: 'visible' });
  await pickerA.locator('button:has-text("Tornade")').first().click();
  await sessA.page.locator('[data-selected-card-id="101"]').waitFor({ state: 'visible' });
  await sessA.page.locator('h3:has-text("2/16")').waitFor({ state: 'visible' });

  // Publish anonymously (anonymous=true) to exercise anonymous publication + identified offer across E!
  await sessA.page.getByLabel('Publier anonymement').check();
  await sessA.page.getByRole('button', { name: 'Publier', exact: true }).click();
  await sessA.page.locator('[data-testid="confirm-dialog-confirm"]').waitFor({ state: 'visible' });
  await bench.captureView(sessA.page, 'E01-publish-trade-confirm-A', {
    step: 'E1', session: 'A', proof: 'Confirmation publication échange lot 2 cartes anonyme (bureau)',
  }, { width: 1440, height: 900 });
  await sessA.page.locator('[data-testid="confirm-dialog-confirm"]').click();

  // Wait for MY_ADS redirect and read dynamically created trade ad ID
  await sessA.page.locator('[data-testid="tab-MY_ADS"][aria-selected="true"]').waitFor({ state: 'visible' });
  const myTradeCard = sessA.page.locator('[data-ad-id]').first();
  await myTradeCard.waitFor({ state: 'visible' });
  const publishedAdId = await myTradeCard.getAttribute('data-ad-id');
  assert.ok(publishedAdId && /^\d+$/.test(publishedAdId), `Expected numeric trade adId, got ${publishedAdId}`);

  const sqlT1 = await bench.sqlSnapshot('E_T1_AFTER_PUBLISH');
  assert.equal(sqlT1.ad.length, 1);
  assert.equal(String(sqlT1.ad[0].id), publishedAdId);
  assert.equal(sqlT1.ad[0].is_anonymous, true);
  assert.deepEqual(sqlT1.to_sell.map((r) => r.user_card_id), [100, 101]);
  assert.equal(sqlT1.user_card.find((u) => u.id === 100).is_locked, true);
  assert.equal(sqlT1.user_card.find((u) => u.id === 101).is_locked, true);
  assert.equal(sqlT1.user_card.find((u) => u.id === 102).is_locked, false);

  bench.recordStep('E1.1', 'A', `Publication échange lot 2 cartes (#100, #101, anonyme) -> annonce #${publishedAdId}`,
    '1 POST 200, 2 cartes verrouillées dans to_sell, présente dans Mes annonces',
    { publishedAdId, toSell: [100, 101] });

  // E1.2: B and C navigate from /inazuma/home -> Marché and find the EXACT same publishedAdId!
  await sessB.page.locator('[data-testid="home-market-button"]').click();
  await sessB.page.waitForURL('**/inazuma/market');
  await sessB.page.locator(`[data-ad-id="${publishedAdId}"]`).waitFor({ state: 'visible' });

  await sessC.page.locator('[data-testid="home-market-button"]').click();
  await sessC.page.waitForURL('**/inazuma/market');
  await sessC.page.locator(`[data-ad-id="${publishedAdId}"]`).waitFor({ state: 'visible' });

  // C opens detail -> verify anonymous seller privacy (NO sellerName, NO "Alpha", NO "Anonyme", NO UUIDs!)
  await sessC.page.locator(`[data-ad-id="${publishedAdId}"]`).click();
  await sessC.page.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });
  const cTradeDetail1 = bench.httpLog.filter((c) => c.session === 'C' && c.path === `/api/inazuma/market/trades/${publishedAdId}`).at(-1);
  assert.ok(cTradeDetail1 && cTradeDetail1.status === 200);
  assert.equal(cTradeDetail1.responseBody.sellerName, undefined);
  assertNoNestedLeaks(cTradeDetail1.responseBody, ['Alpha', 'Anonyme', bench.idA, bench.idB, bench.idC, 'resaleCooldownHours'], 'C anonymous trade detail');
  assert.equal(await sessC.page.locator('[data-testid="detail-seller-name"]').count(), 0, 'Anonymous trade must NOT render sellerName badge');
  await sessC.page.locator('[data-testid="close-detail"]').click();

  // B opens detail of publishedAdId -> inspect lot at 1440px & 375px!
  await sessB.page.locator(`[data-ad-id="${publishedAdId}"]`).click();
  await sessB.page.locator('[data-testid="trade-detail-lot-grid"]').waitFor({ state: 'visible' });
  assert.equal(await sessB.page.locator('[data-testid="trade-lot-card-0"]').isVisible(), true);
  assert.equal(await sessB.page.locator('[data-testid="trade-lot-card-1"]').isVisible(), true);
  await bench.captureView(sessB.page, 'E02-trade-detail-lot-B', {
    step: 'E1', session: 'B', proof: `Consultation lot 2 cartes #${publishedAdId} côté B (bureau)`,
  }, { width: 1440, height: 900 });
  const lotOverflow375 = await bench.captureView(sessB.page, 'E02-trade-detail-lot-B', {
    step: 'E1', session: 'B', proof: `Consultation lot 2 cartes #${publishedAdId} côté B (375 px)`,
  }, { width: 375, height: 812 });
  assert.ok(lotOverflow375.modalOverflow <= 2, `Trade lot detail overflow at 375px: ${JSON.stringify(lotOverflow375)}`);

  // B clicks "Faire une offre" -> right-side editor opens without page navigation!
  await sessB.page.locator('[data-testid="trade-offer-toggle-btn"]').click();
  await sessB.page.locator('[data-testid="offer-add-card-btn"]').waitFor({ state: 'visible' });
  assert.ok(sessB.page.url().endsWith('/inazuma/market'), 'Offer editor must stay inside modal without route change');

  // B selects card #140 (model 103 Meneur de Genie — in 24h resale cooldown, MUST be eligible for trade offer!)
  // and card #141 (model 104 Ouragan)
  await sessB.page.locator('[data-testid="offer-add-card-btn"]').click();
  const pickerB = sessB.page.locator('dialog[open][aria-label="Choisir un modèle"]');
  await pickerB.waitFor({ state: 'visible' });
  await pickerB.locator('button:has-text("Meneur")').first().click();
  await sessB.page.locator('[data-selected-offer-card-id="140"]').waitFor({ state: 'visible' });

  await sessB.page.locator('[data-testid="offer-add-card-btn"]').click();
  await pickerB.waitFor({ state: 'visible' });
  await pickerB.locator('button:has-text("Ouragan")').first().click();
  await sessB.page.locator('[data-selected-offer-card-id="141"]').waitFor({ state: 'visible' });

  // Keep identified (anonymous=false)
  assert.equal(await sessB.page.locator('[data-testid="offer-anonymous-checkbox"]').isChecked(), false);
  // Wait for exact selection check to complete -> submit button enabled
  await sessB.page.locator('[data-testid="offer-submit-btn"]:not([disabled])').waitFor({ state: 'visible' });
  await sessB.page.locator('[data-testid="offer-submit-btn"]').click();

  // ConfirmationDialog opens showing both lots side by side! Capture desktop & 375px!
  await sessB.page.locator('[data-testid="confirm-dialog-confirm"]').waitFor({ state: 'visible' });
  await bench.captureView(sessB.page, 'E03-offer-confirm-B', {
    step: 'E1', session: 'B', proof: 'Confirmation proposition échange deux lots côte à côte (bureau)',
  }, { width: 1440, height: 900 });
  const offerConfirmOverflow375 = await bench.captureView(sessB.page, 'E03-offer-confirm-B', {
    step: 'E1', session: 'B', proof: 'Confirmation proposition échange deux lots côte à côte (375 px)',
  }, { width: 375, height: 812 });
  assert.ok(offerConfirmOverflow375.dialogOverflow <= 2, `Offer confirm overflow at 375px: ${JSON.stringify(offerConfirmOverflow375)}`);

  await sessB.page.locator('[data-testid="confirm-dialog-confirm"]').click();
  // Returns to trade detail; B's PENDING section auto-expands with yellow offer preview!
  const bOfferPreview = sessB.page.locator('[data-testid^="trade-offer-preview-"][data-offer-mine="true"]').first();
  await bOfferPreview.waitFor({ state: 'visible' });
  const offerTestId = await bOfferPreview.getAttribute('data-testid');
  const offerId = offerTestId.replace('trade-offer-preview-', '');
  assert.equal(await bOfferPreview.getAttribute('data-offer-state'), 'PENDING');

  // B checks MY_OFFERS tab shows publishedAdId
  await sessB.page.locator('[data-testid="close-detail"]').click();
  await sessB.page.locator('[data-testid="tab-MY_OFFERS"]').click();
  await sessB.page.locator(`[data-ad-id="${publishedAdId}"]`).waitFor({ state: 'visible' });

  const sqlT2 = await bench.sqlSnapshot('E_T2_AFTER_OFFER_SUBMIT');
  assert.equal(sqlT2.trade_offer.length, 1);
  assert.equal(String(sqlT2.trade_offer[0].id), offerId);
  assert.equal(sqlT2.trade_offer[0].state_id, 1); // PENDING
  assert.equal(sqlT2.trade_offer[0].author, 'B');
  assert.equal(sqlT2.trade_offer[0].is_anonymous, false);
  assert.deepEqual(sqlT2.to_form.map((r) => r.user_card_id), [140, 141]);
  // CRITICAL: PENDING offer locks NOTHING!
  assert.equal(sqlT2.user_card.find((u) => u.id === 140).is_locked, false);
  assert.equal(sqlT2.user_card.find((u) => u.id === 141).is_locked, false);

  bench.recordStep('E1.2', 'B', `Soumission offre #${offerId} (cartes #140, #141, identifiée) sur #${publishedAdId}`,
    'Confirmation 2 lots OK, offre PENDING sans verrou sur #140/#141, visible dans Mes offres',
    { offerId, toForm: [140, 141], sqlLockedAtPending: [false, false] });

  // E2: Spontaneous SSE lights seller diode on A's MY_ADS! A opens publishedAdId detail!
  await sessA.page.locator('[data-testid="tab-diode-MY_ADS"]').waitFor({ state: 'visible', timeout: 8000 });
  await sessA.page.locator(`[data-ad-id="${publishedAdId}"]`).click();
  await sessA.page.locator('[data-testid="trade-section-PENDING"]').waitFor({ state: 'visible' });

  // PENDING section starts collapsed for seller A; expand it via accessible toggle button!
  const pendingToggle = sessA.page.locator('[data-testid="trade-section-toggle-PENDING"]');
  if ((await pendingToggle.getAttribute('aria-expanded')) === 'false') {
    await pendingToggle.click();
  }
  const aOfferPreviewPending = sessA.page.locator(`[data-testid="trade-offer-preview-${offerId}"]`);
  await aOfferPreviewPending.waitFor({ state: 'visible' });

  // Hover/focus offer preview -> interactive tooltip opens showing B's pseudonym "Beta", 2 cards, and action buttons!
  await aOfferPreviewPending.hover();
  await sessA.page.locator(`[data-testid="trade-offer-tooltip-${offerId}"]`).waitFor({ state: 'visible' });
  await sessA.page.locator(`[data-testid="offer-tooltip-username-${offerId}"]:has-text("Beta")`).waitFor({ state: 'visible' });
  assert.equal(await sessA.page.locator(`[data-testid^="offer-tooltip-card-${offerId}-"]`).count(), 2);

  await bench.captureView(sessA.page, 'E04-seller-offer-popover-pending-A', {
    step: 'E2', session: 'A', proof: `Infobulle offre PENDING #${offerId} de Beta côté vendeur A`,
  }, { width: 1440, height: 900 });

  // E2a: Seller A VALIDATES WITHOUT CONFIRMATION!
  await sessA.page.locator(`[data-testid="offer-action-validate-${offerId}"]`).click();
  assert.equal(await sessA.page.locator('dialog[open]').count(), 0, 'Validation must NOT open a confirmation dialog');

  // Offer moves to VALIDATED section (green, auto-expanded)!
  await sessA.page.locator(`[data-testid="trade-section-VALIDATED"] [data-testid="trade-offer-preview-${offerId}"][data-offer-state="VALIDATED"]`).waitFor({ state: 'visible' });

  const sqlT3 = await bench.sqlSnapshot('E_T3_AFTER_VALIDATE');
  assert.equal(sqlT3.trade_offer[0].state_id, 2); // VALIDATED
  // DIFFERENCE PROVEN: #140 and #141 are NOW LOCKED, still owned by B, ad still open, 0 transfers!
  assert.equal(sqlT3.user_card.find((u) => u.id === 140).is_locked, true);
  assert.equal(sqlT3.user_card.find((u) => u.id === 141).is_locked, true);
  assert.equal(sqlT3.user_card.find((u) => u.id === 140).owner, 'B');
  assert.equal(sqlT3.user_card.find((u) => u.id === 100).owner, 'A');
  assert.equal(sqlT3.ad.length, 1);

  // Verify B received spontaneous SSE update (toast kind=offer_validated + diode on MY_OFFERS!)
  const sseValDeadline = Date.now() + 5000;
  while (Date.now() < sseValDeadline) {
    if (bench.sseLog.some((e) => e.session === 'B' && e.event === 'market' && e.data?.type === 'toast' && e.data?.toastKind === 'offer_validated')) break;
    await sessB.page.waitForTimeout(50);
  }
  const bValidatedSse = bench.sseLog.some((e) => e.session === 'B' && e.event === 'market' && e.data?.type === 'toast' && e.data?.toastKind === 'offer_validated');
  assert.ok(bValidatedSse, `B must receive spontaneous offer_validated SSE toast; got ${JSON.stringify(bench.sseLog.filter((e) => e.session === 'B'))}`);
  await sessB.page.locator('[data-testid="tab-diode-MY_OFFERS"]').waitFor({ state: 'visible', timeout: 5000 });

  bench.recordStep('E2a', 'A', `Validation directe offre #${offerId} sans confirmation`,
    '0 dialogue confirmation, offre passe en VALIDATED, cartes #140/#141 verrouillées sous B, aucun transfert',
    { sqlOfferState: 2, sqlLocked140: true, sqlLocked141: true, bValidatedSse });

  // E2b: Seller A ACCEPTS EXPLICITLY WITH CONFIRMATION!
  const aOfferPreviewValidated = sessA.page.locator(`[data-testid="trade-section-VALIDATED"] [data-testid="trade-offer-preview-${offerId}"]`);
  await aOfferPreviewValidated.hover();
  await sessA.page.locator(`[data-testid="offer-action-accept-${offerId}"]`).waitFor({ state: 'visible' });
  await sessA.page.locator(`[data-testid="offer-action-accept-${offerId}"]`).click();

  // Wide ConfirmationDialog MUST open showing side-by-side lot comparison ("Vous cédez" vs "Vous recevez")!
  await sessA.page.locator('[data-testid="confirm-dialog-confirm"]').waitFor({ state: 'visible' });
  const confirmText = (await sessA.page.locator('dialog[open]').textContent()) || '';
  assert.ok(confirmText.includes('Vous cédez') && confirmText.includes('Vous recevez'), `Lot comparison missing in accept dialog: ${confirmText}`);
  assert.ok(confirmText.includes('Beta'), `Offerer public pseudonym Beta expected in accept dialog: ${confirmText}`);

  await bench.captureView(sessA.page, 'E05-seller-accept-confirm-A', {
    step: 'E2', session: 'A', proof: 'Confirmation acceptation explicite avec comparaison côte à côte (bureau)',
  }, { width: 1440, height: 900 });
  const acceptConfirmOverflow375 = await bench.captureView(sessA.page, 'E05-seller-accept-confirm-A', {
    step: 'E2', session: 'A', proof: 'Confirmation acceptation explicite avec comparaison côte à côte (375 px)',
  }, { width: 375, height: 812 });
  assert.ok(acceptConfirmOverflow375.dialogOverflow <= 2, `Accept confirm overflow at 375px: ${JSON.stringify(acceptConfirmOverflow375)}`);

  await sessA.page.locator('[data-testid="confirm-dialog-confirm"]').click();

  // Modal closes after trade completion, ad disappears, notices delivered & acknowledged for A and B!
  await sessA.page.locator('[data-testid="market-detail-modal"]').waitFor({ state: 'hidden', timeout: 10000 });
  // Read immutable test_notice_audit (captured atomically at INSERT inside accept tx) to get exact created IDs without race!
  const sqlPostAcceptAudit = await bench.sqlSnapshot('E_T3B_POST_ACCEPT_AUDIT');
  const createdTradeNotices = sqlPostAcceptAudit.test_notice_audit || [];
  assert.equal(createdTradeNotices.length, 2, `Expected 2 TRADE_COMPLETED notices in audit, got ${JSON.stringify(createdTradeNotices)}`);
  const expectedTradeNoticeA = String(createdTradeNotices.find((n) => n.recipient === 'A')?.id || '');
  const expectedTradeNoticeB = String(createdTradeNotices.find((n) => n.recipient === 'B')?.id || '');
  assert.ok(expectedTradeNoticeA && expectedTradeNoticeB && expectedTradeNoticeA !== expectedTradeNoticeB,
    `Expected distinct trade notice IDs for A and B: ${JSON.stringify(createdTradeNotices)}`);

  const ackDeadline = Date.now() + (process.env.MARKET_10B_FAULT_ACK ? 2500 : 8000);
  while (Date.now() < ackDeadline) {
    const aAck = bench.httpLog.some((c) => c.session === 'A' && c.path === '/api/inazuma/market/notices/ack' && c.status === 200 && c.responseBody?.ok === true && c.requestBody?.ids?.map(String).includes(expectedTradeNoticeA));
    const bAck = bench.httpLog.some((c) => c.session === 'B' && c.path === '/api/inazuma/market/notices/ack' && c.status === 200 && c.responseBody?.ok === true && c.requestBody?.ids?.map(String).includes(expectedTradeNoticeB));
    if (aAck && bAck) break;
    await sessA.page.waitForTimeout(100);
  }

  const sqlT4 = await bench.sqlSnapshot('E_T4_AFTER_ACCEPT');
  // B1 explicit final assertion: exact type & ID read, matching 200 ok:true ACK, SQL disappearance, 0 private notice/SSE for C!
  const ackProofE = assertNoticeAckFlow({
    httpLog: bench.httpLog,
    sseLog: bench.sseLog,
    createdNotices: sqlT4.test_notice_audit || createdTradeNotices,
    finalSqlNotices: sqlT4.market_notification || [],
    expectedByActor: {
      A: { type: 'TRADE_COMPLETED', typeId: 3 },
      B: { type: 'TRADE_COMPLETED', typeId: 3 },
    },
    forbiddenActors: ['C'],
  });
  // Anonymous seller name MUST NOT leak in B's completion notice!
  assertNoNestedLeaks(ackProofE.actors.B.payload, ['Alpha', bench.idA], 'B TRADE_COMPLETED notice');
  assert.equal(sqlT4.ad.length, 0);
  assert.equal(sqlT4.ad_trade.length, 0);
  assert.equal(sqlT4.to_sell.length, 0);
  assert.equal(sqlT4.trade_offer.length, 0);
  assert.equal(sqlT4.to_form.length, 0);
  assert.equal(sqlT4.auction_sale.length, 0);
  assert.equal(sqlT4.user_data.find((u) => u.account === 'A').gold, 5000);
  assert.equal(sqlT4.user_data.find((u) => u.account === 'B').gold, 8000);
  assert.equal(sqlT4.user_data.find((u) => u.account === 'C').gold, 6500);
  assert.equal(sqlT4.user_card.find((u) => u.id === 100).owner, 'B');
  assert.equal(sqlT4.user_card.find((u) => u.id === 101).owner, 'B');
  assert.equal(sqlT4.user_card.find((u) => u.id === 140).owner, 'A');
  assert.equal(sqlT4.user_card.find((u) => u.id === 141).owner, 'A');
  assert.equal(sqlT4.lineup.find((l) => l.id === 5).is_valid, false);
  assert.equal(sqlT4.lineup.find((l) => l.id === 6).is_valid, false);
  assert.equal(sqlT4.lineup.find((l) => l.id === 7).is_valid, true);

  bench.recordStep('E2b/E3', 'A/B/C', `Acceptation explicite offre #${offerId} avec confirmation`,
    'Transfert bidirectionnel [100,101]->B et [140,141]->A, 0 auction_sale, soldes inchangés, 2 avis TRADE_COMPLETED, C intact',
    {
      ackProofE,
      aNotice: ackProofE.actors.A,
      bNotice: ackProofE.actors.B,
      cPrivateSseCount: ackProofE.forbidden.C.privateSseCount,
    });

  // E3 Collections: Open both A and B collections via UI and reconcile every incoming & outgoing copy!
  // A -> Home -> Collection: lost 100 (101) & 101 (102), kept 102 (103), acquired 140 (103 -> now 2 copies of model 103!) & 141 (104)!
  await sessA.page.locator('button[aria-label="Retour à l’accueil"]').click();
  await sessA.page.waitForURL('**/inazuma/home');
  await sessA.page.locator('.locker-navigation').click();
  await sessA.page.waitForURL('**/inazuma/collection/me');
  await sessA.page.locator('.player-grid').first().waitFor({ state: 'visible' });
  await sessA.page.waitForTimeout(300);

  const aAppFinal = bench.httpLog.filter((c) => c.session === 'A' && c.path === '/api/inazuma/users/{A}/cards/players/appearances').at(-1);
  const aFinalIds = aAppFinal.responseBody.map((x) => Number(x.id)).sort((x, y) => x - y);
  assert.deepEqual(aFinalIds, [102, 140, 141], `Expected A final copies [102, 140, 141], got ${JSON.stringify(aFinalIds)}`);

  await bench.captureView(sessA.page, 'E06-collection-final-A', {
    step: 'E3', session: 'A', proof: 'Collection finale A : perte #100/#101, gain #140/#141 (2 exemplaires modèle 103)',
  }, { width: 1440, height: 900 });
  await bench.captureView(sessA.page, 'E06-collection-final-A', {
    step: 'E3', session: 'A', proof: 'Collection finale A (375 px)',
  }, { width: 375, height: 812 });

  // Open model 103 in A's Collection -> proves 2 copies (#102 + acquired #140 with mastery 3!)
  await sessA.page.locator('.player-grid >> text=Meneur').first().click();
  await sessA.page.locator('.detail-layout').waitFor({ state: 'visible' });
  const aModel103Copies = bench.httpLog.filter((c) => c.session === 'A' && c.path === '/api/inazuma/users/{A}/players/cards/103').at(-1);
  assert.deepEqual(aModel103Copies.responseBody.map((x) => Number(x.id)).sort((x, y) => x - y), [102, 140]);
  await bench.captureView(sessA.page, 'E07-collection-model103-two-copies-A', {
    step: 'E3', session: 'A', proof: 'Détail modèle 103 chez A : 2 exemplaires (#102 conservé + #140 acquis)',
  }, { width: 1440, height: 900 });

  // B -> Home -> Collection: lost 140 (103) & 141 (104), kept 142 (102), acquired 100 (101) & 101 (102 -> now 2 copies of model 102!)
  await sessB.page.locator('button[aria-label="Retour à l’accueil"]').click();
  await sessB.page.waitForURL('**/inazuma/home');
  await sessB.page.locator('.locker-navigation').click();
  await sessB.page.waitForURL('**/inazuma/collection/me');
  await sessB.page.locator('.player-grid').first().waitFor({ state: 'visible' });
  await sessB.page.waitForTimeout(300);

  const bAppFinal = bench.httpLog.filter((c) => c.session === 'B' && c.path === '/api/inazuma/users/{B}/cards/players/appearances').at(-1);
  const bFinalIds = bAppFinal.responseBody.map((x) => Number(x.id)).sort((x, y) => x - y);
  assert.deepEqual(bFinalIds, [100, 101, 142], `Expected B final copies [100, 101, 142], got ${JSON.stringify(bFinalIds)}`);

  await bench.captureView(sessB.page, 'E08-collection-final-B', {
    step: 'E3', session: 'B', proof: 'Collection finale B : perte #140/#141, gain #100/#101 (2 exemplaires modèle 102)',
  }, { width: 1440, height: 900 });
  await bench.captureView(sessB.page, 'E08-collection-final-B', {
    step: 'E3', session: 'B', proof: 'Collection finale B (375 px)',
  }, { width: 375, height: 812 });

  // Open model 102 in B's Collection -> proves 2 copies (#142 + acquired #101!)
  await sessB.page.locator('.player-grid >> text=Tornade').first().click();
  await sessB.page.locator('.detail-layout').waitFor({ state: 'visible' });
  const bModel102Copies = bench.httpLog.filter((c) => c.session === 'B' && c.path === '/api/inazuma/users/{B}/players/cards/102').at(-1);
  assert.deepEqual(bModel102Copies.responseBody.map((x) => Number(x.id)).sort((x, y) => x - y), [101, 142]);
  await bench.captureView(sessB.page, 'E09-collection-model102-two-copies-B', {
    step: 'E3', session: 'B', proof: 'Détail modèle 102 chez B : 2 exemplaires (#142 conservé + #101 acquis)',
  }, { width: 1440, height: 900 });

  // C -> Home -> Collection to confirm neutral witness untouched!
  await sessC.page.locator('button[aria-label="Retour à l’accueil"]').click();
  await sessC.page.waitForURL('**/inazuma/home');
  await sessC.page.locator('.locker-navigation').click();
  await sessC.page.waitForURL('**/inazuma/collection/me');
  await sessC.page.locator('.player-grid').first().waitFor({ state: 'visible' });
  const cAppFinal = bench.httpLog.filter((c) => c.session === 'C' && c.path === '/api/inazuma/users/{C}/cards/players/appearances').at(-1);
  assert.deepEqual(cAppFinal.responseBody.map((x) => Number(x.id)), [30]);

  bench.recordStep('E3.Collections', 'A/B/C', 'Rapprochement des collections finales A, B et C',
    'A=[102,140,141] (2x modèle 103), B=[100,101,142] (2x modèle 102), C=[30]',
    { aFinalIds, bFinalIds, cFinalIds: [30] });

  assert.equal(bench.pageErrors.length, 0, `Unexpected page errors: ${JSON.stringify(bench.pageErrors)}`);
  assert.equal(bench.consoleErrors.length, 0, `Unexpected console errors: ${JSON.stringify(bench.consoleErrors)}`);
  assert.equal(bench.failedRequests.length, 0, `Unexpected failed requests: ${JSON.stringify(bench.failedRequests)}`);

  await bench.saveArtifacts({
    verdict: 'OK',
    publishedAdId,
    offerId,
    sellerLotIds: [100, 101],
    offerLotIds: [140, 141],
    lotOverflow375,
    offerConfirmOverflow375,
    acceptConfirmOverflow375,
  });

  console.log(`10A_E_PUBLISHED_AD_ID=${publishedAdId}`);
  console.log('10A_E_CONTINUOUS_TRADE_OK');
} finally {
  await bench.closeAll(sessions);
}
