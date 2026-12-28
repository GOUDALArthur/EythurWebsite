// Lot 10B · B1 · Vérification explicite des avis créés, lus via GET /notices,
// acquittés via POST /notices/ack (exact ID + 200 ok:true), disparus en SQL,
// et de l'absence totale d'avis/SSE privés pour les témoins neutres (C).
import assert from 'node:assert/strict';

const PRIVATE_SSE_TYPES = new Set([
  'notices.changed',
  'balance.changed',
  'inventory.changed',
  'lineups.changed',
  'alerts.changed',
  'toast',
]);

export function assertNoticeAckFlow({
  httpLog,
  sseLog,
  createdNotices,
  finalSqlNotices,
  expectedByActor,
  forbiddenActors = ['C'],
}) {
  const actorNames = Object.keys(expectedByActor);
  assert.equal(
    createdNotices.length,
    actorNames.length,
    `Expected exactly ${actorNames.length} created notices, got ${JSON.stringify(createdNotices)}`,
  );

  const actorsProof = {};
  const seenIds = new Set();

  for (const actor of actorNames) {
    const expected = expectedByActor[actor];
    const matchingCreated = createdNotices.filter((n) => n.recipient === actor);
    assert.equal(
      matchingCreated.length,
      1,
      `Expected exactly 1 created notice for ${actor}, got ${JSON.stringify(matchingCreated)}`,
    );
    const created = matchingCreated[0];
    const noticeId = String(created.id);
    assert.ok(/^\d+$/.test(noticeId), `Invalid created notice id for ${actor}: ${noticeId}`);
    assert.ok(!seenIds.has(noticeId), `Duplicate notice id ${noticeId} across actors`);
    seenIds.add(noticeId);
    if (expected.typeId != null) {
      assert.equal(
        Number(created.type_id),
        Number(expected.typeId),
        `Unexpected SQL type_id for ${actor}: expected ${expected.typeId}, got ${created.type_id}`,
      );
    }

    // 1) Verify actor explicitly read this exact notice ID & expected type via GET /notices
    const reads = httpLog.filter(
      (c) =>
        c.session === actor &&
        c.method === 'GET' &&
        c.path.startsWith('/api/inazuma/market/notices') &&
        c.status === 200 &&
        Array.isArray(c.responseBody?.notices),
    );
    const readEntry = reads
      .flatMap((r) => r.responseBody.notices)
      .find((n) => String(n.id) === noticeId);
    assert.ok(
      readEntry,
      `Actor ${actor} did not read expected notice id=${noticeId} via GET /notices (reads=${JSON.stringify(reads.map((r) => r.responseBody?.notices))})`,
    );
    assert.equal(
      readEntry.type,
      expected.type,
      `Actor ${actor} read wrong notice type for id=${noticeId}: expected ${expected.type}, got ${readEntry.type}`,
    );
    if (expected.amount != null) {
      assert.equal(
        String(readEntry.payload?.amount),
        String(expected.amount),
        `Actor ${actor} read wrong notice amount for id=${noticeId}: ${JSON.stringify(readEntry.payload)}`,
      );
    }

    // 2) Verify actor sent POST /notices/ack containing THIS EXACT noticeId and got 200 {"ok":true}
    const ackCalls = httpLog.filter(
      (c) => c.session === actor && c.method === 'POST' && c.path === '/api/inazuma/market/notices/ack',
    );
    assert.ok(
      ackCalls.length >= 1,
      `Missing POST /notices/ack call for actor ${actor} (expected notice id=${noticeId})`,
    );
    const matchingAck = ackCalls.find(
      (c) =>
        c.status === 200 &&
        c.responseBody?.ok === true &&
        Array.isArray(c.requestBody?.ids) &&
        c.requestBody.ids.map(String).includes(noticeId),
    );
    assert.ok(
      matchingAck,
      `No successful POST /notices/ack with exact notice id=${noticeId} for actor ${actor}; observed ackCalls=${JSON.stringify(ackCalls.map((c) => ({ status: c.status, reqIds: c.requestBody?.ids, res: c.responseBody })))}`,
    );

    // 3) Verify disappearance from live market_notification SQL table
    const stillInSql = finalSqlNotices.some((n) => String(n.id) === noticeId);
    assert.equal(
      stillInSql,
      false,
      `Notice id=${noticeId} for actor ${actor} did NOT disappear from SQL market_notification: ${JSON.stringify(finalSqlNotices)}`,
    );

    actorsProof[actor] = {
      noticeId,
      type: readEntry.type,
      payload: readEntry.payload,
      ackStatus: matchingAck.status,
      ackRequestIds: matchingAck.requestBody.ids.map(String),
      disappearedFromSql: !stillInSql,
    };
  }

  const forbiddenProof = {};
  for (const actor of forbiddenActors) {
    const createdForForbidden = createdNotices.filter((n) => n.recipient === actor);
    assert.equal(
      createdForForbidden.length,
      0,
      `Forbidden actor ${actor} received created notice(s): ${JSON.stringify(createdForForbidden)}`,
    );
    const nonEmptyReads = httpLog.filter(
      (c) =>
        c.session === actor &&
        c.method === 'GET' &&
        c.path.startsWith('/api/inazuma/market/notices') &&
        c.responseBody?.notices?.length > 0,
    );
    assert.equal(
      nonEmptyReads.length,
      0,
      `Forbidden actor ${actor} read non-empty notices: ${JSON.stringify(nonEmptyReads)}`,
    );
    const ackCalls = httpLog.filter(
      (c) => c.session === actor && c.method === 'POST' && c.path === '/api/inazuma/market/notices/ack',
    );
    assert.equal(
      ackCalls.length,
      0,
      `Forbidden actor ${actor} issued unexpected ACK call(s): ${JSON.stringify(ackCalls)}`,
    );
    const privateSse = sseLog.filter(
      (e) => e.session === actor && e.event === 'market' && PRIVATE_SSE_TYPES.has(e.data?.type),
    );
    assert.equal(
      privateSse.length,
      0,
      `Forbidden actor ${actor} received private SSE frame(s): ${JSON.stringify(privateSse)}`,
    );
    forbiddenProof[actor] = {
      createdCount: 0,
      nonEmptyReads: 0,
      ackCount: 0,
      privateSseCount: 0,
    };
  }

  return { actors: actorsProof, forbidden: forbiddenProof };
}
