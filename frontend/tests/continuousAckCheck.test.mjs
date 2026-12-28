// Lot 10B · B1 · Contrôle du banc sur assertNoticeAckFlow (ACK manquant, mauvais identifiant,
// statut en erreur, non-disparition SQL et fuite vers le témoin C).
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { assertNoticeAckFlow } from './continuousAck.mjs';

function buildValidFixtures() {
  return {
    createdNotices: [
      { id: 101, recipient: 'A', type_id: 2, payload: '{"models":["101"],"amount":"250"}' },
      { id: 102, recipient: 'B', type_id: 1, payload: '{"models":["101"],"amount":"250"}' },
    ],
    finalSqlNotices: [],
    httpLog: [
      {
        session: 'A',
        method: 'GET',
        path: '/api/inazuma/market/notices',
        status: 200,
        responseBody: { notices: [{ id: '101', type: 'AUCTION_SOLD', payload: { models: ['101'], amount: '250' } }] },
      },
      {
        session: 'B',
        method: 'GET',
        path: '/api/inazuma/market/notices',
        status: 200,
        responseBody: { notices: [{ id: '102', type: 'AUCTION_WON', payload: { models: ['101'], amount: '250' } }] },
      },
      {
        session: 'A',
        method: 'POST',
        path: '/api/inazuma/market/notices/ack',
        status: 200,
        requestBody: { ids: ['101'] },
        responseBody: { ok: true },
      },
      {
        session: 'B',
        method: 'POST',
        path: '/api/inazuma/market/notices/ack',
        status: 200,
        requestBody: { ids: ['102'] },
        responseBody: { ok: true },
      },
      {
        session: 'C',
        method: 'GET',
        path: '/api/inazuma/market/notices',
        status: 200,
        responseBody: { notices: [] },
      },
    ],
    sseLog: [
      { session: 'C', event: 'market', data: { type: 'ad.removed', adId: '1' } },
    ],
    expectedByActor: {
      A: { type: 'AUCTION_SOLD', typeId: 2, amount: '250' },
      B: { type: 'AUCTION_WON', typeId: 1, amount: '250' },
    },
    forbiddenActors: ['C'],
  };
}

describe('B1 · Contrôle du banc sur les assertions d’acquittement d’avis', () => {
  it('valide un flux nominal A et B complets avec disparition SQL et témoin C muet', () => {
    const proof = assertNoticeAckFlow(buildValidFixtures());
    assert.equal(proof.actors.A.noticeId, '101');
    assert.equal(proof.actors.A.disappearedFromSql, true);
    assert.equal(proof.actors.B.noticeId, '102');
    assert.equal(proof.actors.B.disappearedFromSql, true);
    assert.equal(proof.forbidden.C.createdCount, 0);
  });

  it('échoue si l’ACK d’un acteur (A ou B) est manquant', () => {
    const missingA = buildValidFixtures();
    missingA.httpLog = missingA.httpLog.filter((c) => !(c.session === 'A' && c.path.endsWith('/notices/ack')));
    assert.throws(() => assertNoticeAckFlow(missingA), /Missing POST \/notices\/ack call for actor A/);

    const missingB = buildValidFixtures();
    missingB.httpLog = missingB.httpLog.filter((c) => !(c.session === 'B' && c.path.endsWith('/notices/ack')));
    assert.throws(() => assertNoticeAckFlow(missingB), /Missing POST \/notices\/ack call for actor B/);
  });

  it('échoue si l’ACK porte un mauvais identifiant d’avis', () => {
    const wrongId = buildValidFixtures();
    const bAck = wrongId.httpLog.find((c) => c.session === 'B' && c.path.endsWith('/notices/ack'));
    bAck.requestBody.ids = ['999999'];
    assert.throws(() => assertNoticeAckFlow(wrongId), /No successful POST \/notices\/ack with exact notice id=102/);
  });

  it('échoue si la réponse HTTP d’ACK est en erreur ou si l’avis persiste en SQL', () => {
    const failedAck = buildValidFixtures();
    const aAck = failedAck.httpLog.find((c) => c.session === 'A' && c.path.endsWith('/notices/ack'));
    aAck.status = 500;
    assert.throws(() => assertNoticeAckFlow(failedAck), /No successful POST \/notices\/ack with exact notice id=101/);

    const stillInSql = buildValidFixtures();
    stillInSql.finalSqlNotices = [{ id: 102, recipient: 'B', type_id: 1 }];
    assert.throws(() => assertNoticeAckFlow(stillInSql), /did NOT disappear from SQL/);
  });

  it('échoue si le témoin C reçoit un avis ou une trame SSE privée', () => {
    const cSse = buildValidFixtures();
    cSse.sseLog.push({ session: 'C', event: 'market', data: { type: 'notices.changed' } });
    assert.throws(() => assertNoticeAckFlow(cSse), /Forbidden actor C received private SSE/);
  });
});
