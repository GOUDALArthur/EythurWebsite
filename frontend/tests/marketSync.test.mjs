import {createPinia,setActivePinia} from 'pinia'
import test from 'node:test'
import assert from 'node:assert/strict'
import { registerHooks } from 'node:module'
import { pathToFileURL } from 'node:url'
import { resolve } from 'node:path'

const root = new URL('../src/modules/inazuma-tcg/',import.meta.url).pathname.replace(/^\/(.:)/,'$1')
const storeUrl = pathToFileURL(resolve(root, 'stores/marketStore.ts')).href
const asModule = code => 'data:text/javascript;charset=utf-8,' + encodeURIComponent(code)
const replacements = new Map([
  ['@/lib/api/api', asModule('export class ApiError extends Error {}')],
  ['./cardRarityStore', asModule('export const useCardRarityStore = () => ({})')],
  ['../utils/market', pathToFileURL(resolve(root, 'utils/market.ts')).href],
  ['../services/marketService', asModule(`
    export const fetchMarketBalance = async () => ({})
    export const fetchMarketAlerts = async () => ({participantEvents:[],sellerAdIds:[],hasPendingNotices:false})
    export const fetchMarketAds = async params => globalThis.replyPage(params)
    export const recheckMarketAds = async ids => {
      const result = await globalThis.replyPage({ids,limit:60})
      const items = result.accessible ?? result.items
      return {items,members:{MARKET:result.items.map(ad=>ad.id),MY_OFFERS:items.map(ad=>ad.id),MY_ADS:[],FAVORITES:[]}}
    }
    export const fetchAuctionDetail = async id => globalThis.detailReply ?? ({
      id, isLeading: true, isMine: false, bids: [], state: 'AWAITING_DECISION', version: '2'
    })
    export const fetchMarketCatalog = async () => ({models:[]})
    export const fetchTradeDetail = () => { throw Error('unexpected trade') }
    export const issueMarketOperation = async () => ({operationId:'00000000-0000-0000-0000-000000000001'})
    export const setMarketFavorite = async () => globalThis.favoriteReply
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
  globalThis.detailReply = null
  setActivePinia(createPinia())
  const store = useMarketStore()
  store.accountId = 'synthetic'
  return store
}
const ad = (id, version = '1') => ({id:String(id), type:'AUCTION', version, state:'ACTIVE'})
const page = (items, nextCursor = null) => ({items, nextCursor})
const slots = store => store.tabMemory.MARKET.slots
const ads = store => slots(store).filter(s => s.kind === 'ad')
const first = async () => {
  globalThis.detailReply = null
  setActivePinia(createPinia())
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
  s.openDetail = {adId:'1', type:'AUCTION', data:ad(1), loading:false}
  globalThis.replyPage = () => ({...page([]),accessible:[{...ad(1,'2'),state:'AWAITING_DECISION'}]})
  await s.syncMarket()
  assert.equal(s.openDetail?.data?.state, 'AWAITING_DECISION')
  assert.equal(s.closedNotice, null)
  assert.equal(ads(s).length,0)
})

test('D3 · Une synchronisation couvre aussi la troisième page affichée', async () => {
  const s = init()
  const items = Array.from({length:96}, (_,i) => ad(i+1))
  const respond = ({cursor,limit,ids}) => {
    if(ids) return page(items.filter(item=>ids.includes(item.id)))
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

test('D4 · purge après réception puis nouvelle lecture autorisée', async () => {
  const s = await first()
  s.purgeInaccessibleAd('1')
  assert.equal(ads(s).length,0)
  await s.loadTab()
  assert.equal(ads(s).length,1)
})

test('D5 · versions exactes, phase et favori à version égale', async () => {
  const s = init()
  const lead = {...ad(1,'9007199254740993'),isFavorite:true}
  globalThis.replyPage = () => page([lead,ad(1,'9007199254740992')])
  await s.loadTab()
  assert.equal(ads(s).length,1)
  globalThis.replyPage = () => page([ad(1,'9007199254740992')])
  await s.syncMarket()
  assert.equal(ads(s)[0].ad.version,lead.version)
  globalThis.replyPage = () => page([{...lead,isFavorite:false}])
  await s.syncMarket()
  assert.equal(ads(s)[0].ad.isFavorite,false)
})

test('Rang puis sortie de filtre sans perte de droits', async () => {
  const s = await first()
  globalThis.replyPage = ({ids}) => ids ? page([ad(1)]) : page([ad(2)],'cursor')
  await s.syncMarket()
  assert.equal(ads(s)[0].id,'1')
  assert.equal(s.hasPendingRefresh,true)
  s.tabMemory.MY_OFFERS.slots = structuredClone([{kind:'ad',id:'1',ad:ad(1)}])
  globalThis.replyPage = () => ({...page([]),accessible:[ad(1)]})
  await s.syncMarket()
  assert.equal(ads(s).length,0)
  assert.equal(s.tabMemory.MY_OFFERS.slots[0].kind,'ad')
})

test('D2 · relecture avant le détail, phase calculée à version stable', async () => {
  const s = await first()
  const wait = Promise.withResolvers()
  globalThis.detailReply = wait.promise
  s.openDetail = {adId:'1',type:'AUCTION',data:ad(1),loading:false}
  const decision = {...ad(1),state:'AWAITING_DECISION',bids:[],isLeading:true}
  globalThis.replyPage = () => ({...page([]),accessible:[decision]})
  const pending = s.syncMarket()
  await new Promise(resolve=>setImmediate(resolve))
  assert.equal(ads(s).length,0)
  assert.ok(s.openDetail)
  wait.resolve(decision)
  await pending
  assert.equal(s.openDetail.data.state,'AWAITING_DECISION')
  assert.equal(s.closedNotice,null)
})

test('D5 · réponses dans l’ordre et lecture du compte précédent', async () => {
  const s = await first()
  for (const version of ['2','3']) {
    globalThis.replyPage = () => page([ad(1,version)])
    await s.syncMarket()
    assert.equal(ads(s)[0].ad.version,version)
  }
  const send = delayed()
  const pending = s.loadTab()
  s.ensureAccount('other')
  s.ensureAccount('synthetic')
  send(page([ad(2)]))
  await pending
  assert.equal(ads(s).length,0)
})

test('Bornes simultanées et reprise automatique après incident', async t => {
  t.mock.timers.enable({apis:['setTimeout']})
  const s = await first()
  let calls = 0
  globalThis.replyPage = ({ids}) => {
    if(ids && ++calls === 1) throw Error('offline')
    return page([ad(1,'2')])
  }
  s.notifyBoundaryCrossed('1','end')
  s.notifyBoundaryCrossed('2','end')
  await new Promise(resolve=>setImmediate(resolve))
  assert.equal(calls,1)
  assert.equal(ads(s)[0].ad.version,'1')
  t.mock.timers.tick(4001)
  await new Promise(resolve=>setImmediate(resolve))
  assert.equal(calls,2)
  assert.equal(ads(s)[0].ad.version,'2')
})

test('Favori sans révision métier et réponse après aller-retour du compte', async () => {
  const s = await first()
  const send = delayed()
  const pending = s.syncMarket()
  globalThis.favoriteReply = {ok:true}
  await s.toggleFavorite('1',false)
  send(page([{...ad(1),isFavorite:false}]))
  await pending
  assert.equal(ads(s)[0].ad.isFavorite,true)
  const late = Promise.withResolvers()
  globalThis.favoriteReply = late.promise
  const old = s.toggleFavorite('1',true)
  await new Promise(resolve=>setImmediate(resolve))
  s.ensureAccount('other')
  s.ensureAccount('synthetic')
  globalThis.replyPage = () => page([{...ad(1),isFavorite:true}])
  await s.loadTab()
  late.resolve({ok:true})
  await old
  assert.equal(ads(s)[0].ad.isFavorite,true)
})

test('Page sans nouvel identifiant puis continuation', async () => {
  const s = init()
  globalThis.replyPage = () => page([ad(1),ad(1,'2')],'a')
  await s.loadTab()
  globalThis.replyPage = () => page([ad(1,'3')],'b')
  await s.loadMore()
  assert.equal(ads(s)[0].ad.version,'3')
  globalThis.replyPage = ({cursor}) => cursor === 'b' ? page([ad(2)]) : page([])
  await s.loadMore()
  assert.deepEqual(ads(s).map(slot=>slot.id),['1','2'])
})
