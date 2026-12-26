// Diagnostic local pour la révision reçue du lot 05. Node 24, sans dépendance.
// Depuis la racine du dépôt, exécuter node --test docs/marche/marche-lot-05-reprise/diagnostic-05.mjs
// Ce harnais simule uniquement les dépendances du store. Les tests de correction
// doivent aussi couvrir le vrai store Pinia, le rendu et le contrat HTTP.
import test from 'node:test'
import assert from 'node:assert/strict'
import { registerHooks } from 'node:module'
import { pathToFileURL } from 'node:url'
import { resolve } from 'node:path'

const root = resolve('frontend/src/modules/inazuma-tcg')
const storeUrl = pathToFileURL(resolve(root, 'stores/marketStore.ts')).href
const asModule = code => 'data:text/javascript;charset=utf-8,' + encodeURIComponent(code)
const replacements = new Map([
  ['pinia', asModule('export const defineStore = (_id, create) => create')],
  ['vue', asModule('export const ref = value => ({value}), shallowRef = ref, computed = fn => ({ get value() { return fn() } })')],
  ['@/lib/api/api', asModule('export class ApiError extends Error {}')],
  ['./cardRarityStore', asModule('export const useCardRarityStore = () => ({})')],
  ['../utils/market', pathToFileURL(resolve(root, 'utils/market.ts')).href],
  ['../services/marketService', asModule(`
    export const fetchMarketBalance = async () => ({})
    export const fetchMarketAlerts = async () => ({participantEvents:[],sellerAdIds:[],hasPendingNotices:false})
    export const fetchMarketAds = params => globalThis.replyPage(params)
    export const fetchAuctionDetail = async id => ({
      id, isLeading: true, isMine: false, bids: [], state: 'AWAITING_DECISION', version: '2'
    })
    export const fetchMarketCatalog = () => { throw Error('unexpected catalog') }
    export const fetchTradeDetail = () => { throw Error('unexpected trade') }
    export const issueMarketOperation = () => { throw Error('unexpected operation') }
    export const setMarketFavorite = () => { throw Error('unexpected favorite') }
  `)]
])
const hooks = registerHooks({
  resolve(specifier, context, next) {
    if (context.parentURL === storeUrl && replacements.has(specifier)) {
      return {url: replacements.get(specifier), shortCircuit: true}
    }
    return next(specifier, context)
  }
})
const {useMarketStore} = await import(storeUrl)
hooks.deregister()

function init() {
  const store = useMarketStore()
  store.accountId.value = 'synthetic'
  return store
}
const ad = (id, version = '1') => ({id:String(id), type:'AUCTION', version, state:'ACTIVE'})
const page = (items, nextCursor = null) => ({items, nextCursor})
const slots = store => store.tabMemory.value.MARKET.slots
const ads = store => slots(store).filter(s => s.kind === 'ad')
const first = async () => {
  const store = init()
  globalThis.replyPage = () => page([ad(1)])
  await store.loadTab()
  return store
}
const delayed = () => {
  const wait = Promise.withResolvers()
  globalThis.replyPage = () => wait.promise
  return wait.resolve
}

test('D1 · Dédupliquer deux pages qui se chevauchent après reconstruction', async () => {
  const s = init()
  globalThis.replyPage = () => page([ad(1), ad(2)], 'suite')
  await s.loadTab()
  globalThis.replyPage = () => ({...page([ad(2), ad(3)]), reconstructed:true})
  await s.loadMore()
  assert.deepEqual(ads(s).map(x=>x.id), ['1','2','3'])
})

test('D2 · Un détail encore autorisé reste ouvert au passage en décision', async () => {
  const s = await first()
  s.openDetail.value = {adId:'1', type:'AUCTION', data:ad(1), loading:false}
  globalThis.replyPage = () => page([])
  await s.syncMarket()
  assert.equal(s.openDetail.value?.data?.state, 'AWAITING_DECISION')
  assert.equal(s.closedNotice.value, null)
})

test('D3 · Une synchronisation couvre aussi la troisième page affichée', async () => {
  const s = init()
  const items = Array.from({length:96}, (_,i) => ad(i+1))
  const respond = ({cursor,limit}) => {
    const start = Number(cursor || 0)
    return page(items.slice(start,start+limit), start+limit < items.length ? String(start+limit) : null)
  }
  globalThis.replyPage = respond
  await s.loadTab()
  await s.loadMore()
  await s.loadMore()
  assert.equal(ads(s).length,72)
  items.splice(69,1)
  await s.syncMarket()
  assert.equal(ads(s).some(slot=>slot.id === '70'), false, 'La fiche 70 supprimée est encore en mémoire')
})

test('D4 · Une ancienne page ne restaure pas une annonce purgée', async () => {
  const s = init()
  const send = delayed()
  const pending = s.loadTab()
  s.purgeInaccessibleAd('1')
  send(page([ad(1)]))
  await pending
  assert.equal(ads(s).length, 0)
})

test('D5 · Une ancienne synchronisation ne remplace pas la version 3 par la 2', async () => {
  const s = await first()
  const send = delayed()
  const pending = s.syncMarket()
  globalThis.replyPage = () => page([ad(1,'3')])
  await s.syncMarket()
  send(page([ad(1,'2')]))
  await pending
  assert.equal(ads(s)[0].ad.version,'3')
})
