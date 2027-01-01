import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import {
  positive,
  mergeWish,
  validWish,
  localMinute,
  maximum,
  duration,
  formatResaleDelay,
  minutes,
  resolveLocalMinuteCandidates,
  resolveSchedule,
  scheduleInputBounds,
} from '../src/modules/inazuma-tcg/utils/publication.ts';

test('Délai de remise en vente arrondi à la minute supérieure', () => {
  assert.equal(formatResaleDelay(1), '1 min');
  assert.equal(formatResaleDelay(3_599_999), '1 h');
  assert.equal(formatResaleDelay(86_400_000), '1 j');
  assert.equal(formatResaleDelay(3075 * 60_000), '2 j 3 h 15 min');
});

test('P04 prix décimaux positifs exacts', () => {
  for (const s of ['0', '-1', '', '1.5', '2e4', '9223372036854775808', 42]) assert.equal(positive(s), false);
  for (const s of ['1', '9007199254740993', '9223372036854775807']) assert.equal(positive(s), true);
});

const wish = {
  modelId: '101',
  quantity: '13',
  isFoil: true,
  isFullArt: false,
  isPrismatic: false,
  isUpgraded: true,
  isMaxed: true,
};

test('P05 P06 édition, fusion, plafond et égalité stricte', () => {
  const rows = [wish, { ...wish, isMaxed: false, quantity: '3' }];
  assert.deepEqual(mergeWish(rows, 1, { ...wish, quantity: '3' }, 16), [{ ...wish, quantity: '16' }]);
  assert.deepEqual(mergeWish(rows, 1, { ...wish, quantity: '4' }, 16), [{ ...wish, quantity: '17' }]);
  const full = Array.from({ length: 16 }, (_, i) => ({ ...wish, modelId: String(i + 1), quantity: '20' }));
  assert.equal(mergeWish(full, -1, { ...wish, modelId: '17' }, 16), null);
  assert.equal(mergeWish(full, -1, full[0], 16)[0].quantity, '40');
  assert.equal(mergeWish(full, 1, full[0], 16).length, 15);
  assert.equal(mergeWish(full, -1, { ...full[0], quantity: '9223372036854775807' }, 16), null);
  for (const k of ['isMaxed', 'isUpgraded', 'isFoil', 'isPrismatic', 'isFullArt']) {
    assert.equal(mergeWish(rows, 1, { ...wish, quantity: '3', [k]: !wish[k] }, 16).length, 2);
  }
  assert.equal(validWish({ ...wish, quantity: 3 }), false);
  assert.equal(rows[1].quantity, '3');
});

test('P07 minuit, secondes et limites variables', () => {
  const t = Date.parse('2026-12-26T23:59:00');
  const rules = { startLimitMinutes: 720, endLimitMinutes: 1440 };
  const when = (n) => localMinute(t + n * 60000);
  assert.equal(maximum(t, '', rules), minutes('24:00'));
  assert.equal(maximum(t, when(720), rules), 720);
  assert.equal(maximum(t, when(721), rules), -1);
  assert.equal(maximum(t + 15000, when(720), rules), 720);
  assert.equal(maximum(t + 1, when(0), rules), -1);
  assert.equal(maximum(t, when(1), { startLimitMinutes: 2, endLimitMinutes: 42 }), 41);
  for (const n of [29, 30, 720, 1440]) assert.equal(minutes(duration(n)), n);
  assert.equal(minutes('00:60'), 0);
});

function runInTz(tz, script) {
  const pubUrl = new URL('../src/modules/inazuma-tcg/utils/publication.ts', import.meta.url).href;
  const code = `import * as pub from ${JSON.stringify(pubUrl)};\n${script}`;
  execFileSync(process.execPath, ['--input-type=module', '-e', code], {
    env: { ...process.env, TZ: tz },
    stdio: 'pipe',
  });
}

test('R4 · Europe/Paris repli du 25 octobre 2026 (occurrence unique, double occurrence et restauration périmée)', () => {
  runInTz(
    'Europe/Paris',
    `
    import assert from 'node:assert/strict';
    const rules = { startLimitMinutes: 720, endLimitMinutes: 1440 };

    // 1) 01:10 UTC (= 02:10 CET après repli) -> seul 01:30 UTC (UTC+1) est valide pour 02:30 -> max = 1420 (23:40)
    const afterFold = Date.parse('2026-10-25T01:10:00Z');
    const cands = pub.resolveLocalMinuteCandidates('2026-10-25T02:30');
    assert.deepEqual(cands, [Date.parse('2026-10-25T00:30:00Z'), Date.parse('2026-10-25T01:30:00Z')]);
    const single = pub.resolveSchedule(afterFold, '2026-10-25T02:30', rules);
    assert.equal(single.status, 'resolved');
    assert.equal(single.candidates.length, 1);
    assert.equal(single.selected.iso, '2026-10-25T01:30:00.000Z');
    assert.equal(single.selected.offsetLabel, 'UTC+1');
    assert.equal(single.selected.maxMinutes, 1420);
    assert.equal(pub.duration(single.selected.maxMinutes), '23:40');
    assert.equal(pub.maximum(afterFold, '2026-10-25T02:30', rules), 1420);

    // 2) 22:00 UTC le 24 oct (= 00:00 CEST) -> les DEUX occurrences de 02:30 sont dans +12h
    const beforeFold = Date.parse('2026-10-24T22:00:00Z');
    const ambig = pub.resolveSchedule(beforeFold, '2026-10-25T02:30', rules);
    assert.equal(ambig.status, 'ambiguous');
    assert.equal(ambig.selected, null);
    assert.deepEqual(ambig.candidates.map(c => [c.iso, c.offsetLabel, c.maxMinutes]), [
      ['2026-10-25T00:30:00.000Z', 'UTC+2', 1290],
      ['2026-10-25T01:30:00.000Z', 'UTC+1', 1230],
    ]);
    const pick1 = pub.resolveSchedule(beforeFold, '2026-10-25T02:30', rules, '2026-10-25T00:30:00.000Z');
    assert.equal(pick1.status, 'resolved');
    assert.equal(pick1.selected.iso, '2026-10-25T00:30:00.000Z');
    assert.equal(pick1.selected.maxMinutes, 1290);
    const pick2 = pub.resolveSchedule(beforeFold, '2026-10-25T02:30', rules, '2026-10-25T01:30:00.000Z');
    assert.equal(pick2.status, 'resolved');
    assert.equal(pick2.selected.iso, '2026-10-25T01:30:00.000Z');
    assert.equal(pick2.selected.maxMinutes, 1230);

    // 3) Restauration d’un brouillon ayant choisi UTC+2 une fois 00:30Z passé : ne jamais basculer silencieusement vers UTC+1
    const staleRestore = pub.resolveSchedule(afterFold, '2026-10-25T02:30', rules, '2026-10-25T00:30:00.000Z');
    assert.equal(staleRestore.selected, null);
    assert.equal(staleRestore.status, 'out_of_range');

    // 4) Bornes natives datetime-local pendant le repli : 02:15 post-repli ne doit pas être bloqué par 02:50 pré-repli
    const at0250Cest = Date.parse('2026-10-25T00:50:00Z');
    const bounds = pub.scheduleInputBounds(at0250Cest, 720);
    assert.ok(bounds.min <= '2026-10-25T02:15', 'min=' + bounds.min);
    assert.ok(bounds.max >= '2026-10-25T02:15', 'max=' + bounds.max);
    `,
  );
});

test('R4 · Europe/Paris saut du 29 mars 2026 à 02:30 refusé sans décalage silencieux', () => {
  runInTz(
    'Europe/Paris',
    `
    import assert from 'node:assert/strict';
    const rules = { startLimitMinutes: 720, endLimitMinutes: 1440 };
    const beforeGap = Date.parse('2026-03-29T00:15:00Z'); // 01:15 CET
    assert.deepEqual(pub.resolveLocalMinuteCandidates('2026-03-29T02:30'), []);
    const res = pub.resolveSchedule(beforeGap, '2026-03-29T02:30', rules);
    assert.equal(res.status, 'nonexistent');
    assert.equal(res.selected, null);
    assert.equal(pub.maximum(beforeGap, '2026-03-29T02:30', rules), -1);

    // 03:30 CEST (01:30 UTC, dans 75 min) reste valide
    const valid = pub.resolveSchedule(beforeGap, '2026-03-29T03:30', rules);
    assert.equal(valid.status, 'resolved');
    assert.equal(valid.selected.iso, '2026-03-29T01:30:00.000Z');
    assert.equal(valid.selected.maxMinutes, 1365);
    `,
  );
});

test('R4 · Cas ordinaire sous UTC et rejet hors plage', () => {
  runInTz(
    'UTC',
    `
    import assert from 'node:assert/strict';
    const rules = { startLimitMinutes: 720, endLimitMinutes: 1440 };
    const now = Date.parse('2026-06-15T10:00:00Z');
    const ok = pub.resolveSchedule(now, '2026-06-15T12:30', rules);
    assert.equal(ok.status, 'resolved');
    assert.equal(ok.candidates.length, 1);
    assert.equal(ok.selected.iso, '2026-06-15T12:30:00.000Z');
    assert.equal(ok.selected.maxMinutes, 1290);

    const past = pub.resolveSchedule(now, '2026-06-15T09:59', rules);
    assert.equal(past.status, 'out_of_range');
    assert.equal(past.selected, null);

    const tooFar = pub.resolveSchedule(now, '2026-06-15T22:01', rules);
    assert.equal(tooFar.status, 'out_of_range');
    assert.equal(tooFar.selected, null);
    `,
  );
});
