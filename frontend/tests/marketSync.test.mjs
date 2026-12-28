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

test('R1 · Grille publique vide découvre la nouvelle annonce après publication (MARKET -> MY_ADS -> MARKET)', async () => {
  const s = init()
  let live = false
  const calls = []
  globalThis.replyPage = ({tab, ids}) => {
    if (ids) return page(live ? [ad(2)] : [])
    calls.push(tab)
    return page(live ? [ad(2)] : [])
  }
  await s.loadTab('MARKET')
  assert.equal(ads(s).length, 0)
  live = true
  await s.showPublished()
  assert.deepEqual(s.tabMemory.MY_ADS.slots.map(x => x.id), ['2'])
  await s.setTab('MARKET')
  assert.deepEqual(calls, ['MARKET', 'MY_ADS', 'MARKET'])
  assert.deepEqual(ads(s).map(x => x.id), ['2'])
  assert.equal(s.hasPendingRefresh, false)
})

test('R1 · Grille personnelle paginée triée et erreur de lecture isolée après succès de publication', async () => {
  const s = init()
  let failOnce = false
  const seenSorts = []
  globalThis.replyPage = ({tab, sort, cursor}) => {
    if (tab === 'MY_ADS') seenSorts.push(sort)
    if (failOnce) {
      failOnce = false
      throw new Error('Panne lecture MY_ADS')
    }
    if (cursor === 'p2') return page([ad(2)])
    return page([ad(1)], 'p2')
  }
  await s.setTab('MY_ADS')
  await s.setSort('PRICE_DESC', 'MY_ADS')
  await s.loadMore('MY_ADS')
  assert.deepEqual(s.tabMemory.MY_ADS.slots.map(x => x.id), ['1', '2'])

  // Publication succeeds, then first page read fails -> listError is set, retry reads page 1 sorted
  failOnce = true
  await s.showPublished()
  assert.equal(s.listError, 'Panne lecture MY_ADS')
  assert.equal(s.tabMemory.MY_ADS.slots.length, 0)
  globalThis.replyPage = ({tab, sort}) => {
    if (tab === 'MY_ADS') seenSorts.push(sort)
    return page([ad(99), ad(1)])
  }
  await s.loadTab('MY_ADS', {reset: true})
  assert.equal(s.listError, null)
  assert.deepEqual(s.tabMemory.MY_ADS.slots.map(x => x.id), ['99', '1'])
  assert.equal(seenSorts.at(-1), 'PRICE_DESC')
})

test('R1 · Grille publique filtrée 3 pages : publication incluse signale le renouvellement, publication exclue ignorée, pas de doublon', async () => {
  const s = init()
  await s.updateFilters({ type: 'AUCTION', isFoil: true })
  const items = Array.from({length: 72}, (_, i) => ad(i + 1))
  let publishedIncluded = false
  let publishedExcluded = false
  globalThis.replyPage = ({tab, cursor, limit = 24, ids, filters}) => {
    if (ids) {
      const all = [...items, ...(publishedIncluded ? [ad(200)] : []), ...(publishedExcluded ? [ad(201)] : [])]
      return page(all.filter(x => ids.includes(x.id)))
    }
    if (tab === 'MY_ADS') {
      return page([...(publishedExcluded ? [ad(201)] : []), ...(publishedIncluded ? [ad(200)] : [])])
    }
    assert.equal(filters?.type, 'AUCTION')
    assert.equal(filters?.isFoil, true)
    const visible = publishedIncluded ? [ad(200), ...items] : items
    const start = Number(cursor || 0)
    return page(visible.slice(start, start + limit), start + limit < visible.length ? String(start + limit) : null)
  }
  await s.loadTab('MARKET', {reset: true})
  await s.loadMore('MARKET')
  await s.loadMore('MARKET')
  assert.equal(ads(s).length, 72)
  s.saveScrollAnchor('MARKET', {anchorId: '50', anchorOffset: 140, anchorNeighbors: ['49', '51'], scrollY: 1800})

  // Case 1: published ad excluded by MARKET filter -> never shown and no pending refresh
  publishedExcluded = true
  await s.showPublished()
  await s.setTab('MARKET')
  assert.equal(ads(s).length, 72)
  assert.equal(ads(s).some(x => x.id === '201'), false)
  assert.equal(s.hasPendingRefresh, false)
  assert.equal(s.tabMemory.MARKET.anchorId, '50')
  assert.equal(s.tabMemory.MARKET.scrollY, 1800)

  // Case 2: published ad matches MARKET filter -> anchor/slots preserved, pending refresh signaled ONLY on MARKET
  publishedIncluded = true
  await s.showPublished()
  assert.equal(s.hasPendingRefresh, false, 'L’indicateur ne doit pas s’allumer sur MY_ADS')
  await s.setTab('MARKET')
  assert.equal(s.hasPendingRefresh, true, 'Renouvellement signalé sur MARKET')
  assert.equal(ads(s).length, 72, 'Emplacements existants préservés avant actualisation')
  assert.equal(s.tabMemory.MARKET.anchorId, '50')
  assert.equal(s.tabMemory.MARKET.scrollY, 1800)

  // Apply refresh on demand -> page 1 updated, zero duplicates, indicator cleared
  await s.syncMarket({forceFullRefresh: true})
  assert.equal(s.hasPendingRefresh, false)
  assert.equal(ads(s)[0].id, '200')
  assert.equal(new Set(ads(s).map(x => x.id)).size, ads(s).length, 'Aucun doublon après mise à jour')
})

test('R2 · Actualisation non destructive de la grille masquée (pages, ancre, défilement, filtres et tri conservés)', async () => {
  const s = init()
  await s.updateFilters({ isFoil: true })
  await s.setSort('PRICE_DESC', 'MARKET')
  globalThis.replyPage = ({cursor}) => cursor ? page([ad(2)]) : page([ad(1)], 'page2')
  await s.loadTab('MARKET', {reset: true})
  await s.loadMore('MARKET')
  s.saveScrollAnchor('MARKET', {anchorId: '2', anchorOffset: 118, anchorNeighbors: ['1'], scrollY: 840})

  // Refreshing balance/alerts/catalog from Publish must NEVER reset hidden MARKET memory
  await Promise.all([s.loadBalance(), s.loadAlerts(), s.loadCatalog(true)])
  const m = s.tabMemory.MARKET
  assert.deepEqual(m.slots.map(x => x.id), ['1', '2'])
  assert.equal(m.anchorId, '2')
  assert.equal(m.scrollY, 840)
  assert.equal(s.sorts.MARKET, 'PRICE_DESC')
  assert.equal(s.filters.isFoil, true)
})

test('U07/U15 · isolation de saisie par compte et annonce, Mes offres déjà chargé actualisé après enchère sans détruire MARKET', async () => {
  const s = init()
  // Draft isolation across ads and accounts
  s.setAuctionBidDraft('10', '150', true)
  s.setAuctionBidDraft('11', '300', false)
  assert.deepEqual(s.getAuctionBidDraft('10'), { value: '150', custom: true })
  assert.deepEqual(s.getAuctionBidDraft('11'), { value: '300', custom: false })
  s.ensureAccount('other-account')
  assert.equal(s.getAuctionBidDraft('10'), undefined, 'Aucune saisie ne passe d’un compte à l’autre')
  s.ensureAccount('synthetic')

  // Load MY_OFFERS first (empty or with 1 existing ad), then filtered multi-page MARKET with anchor
  let offersAds = [ad(90)]
  const marketItems = Array.from({ length: 48 }, (_, i) => ad(i + 1))
  globalThis.replyPage = ({ tab, cursor, limit = 24, ids }) => {
    if (ids) return page(marketItems.filter((x) => ids.includes(x.id)))
    if (tab === 'MY_OFFERS') return page(offersAds)
    const start = Number(cursor || 0)
    return page(marketItems.slice(start, start + limit), start + limit < marketItems.length ? String(start + limit) : null)
  }

  await s.loadTab('MY_OFFERS', { reset: true })
  assert.equal(s.tabMemory.MY_OFFERS.loaded, true)
  assert.deepEqual(s.tabMemory.MY_OFFERS.slots.map((x) => x.id), ['90'])

  await s.updateFilters({ type: 'AUCTION', isFoil: true })
  await s.loadTab('MARKET', { reset: true })
  await s.loadMore('MARKET')
  assert.equal(ads(s).length, 48)
  s.saveScrollAnchor('MARKET', { anchorId: '30', anchorOffset: 120, anchorNeighbors: ['29', '31'], scrollY: 1400 })

  // Bid succeeds on ad 30 while MY_OFFERS was already loaded
  s.setAuctionBidDraft('30', '250', true)
  offersAds = [ad(30, '2'), ad(90)]
  await s.afterAuctionBidSuccess('30')

  // Draft cleared, MARKET filters/pages/anchor intact, MY_OFFERS invalidated so switching shows ad 30 immediately
  assert.equal(s.getAuctionBidDraft('30'), undefined)
  assert.equal(ads(s).length, 48)
  assert.equal(s.tabMemory.MARKET.anchorId, '30')
  assert.equal(s.tabMemory.MARKET.scrollY, 1400)
  assert.equal(s.filters.type, 'AUCTION')
  assert.equal(s.filters.isFoil, true)
  assert.equal(s.tabMemory.MY_OFFERS.loaded, false)

  await s.setTab('MY_OFFERS')
  assert.deepEqual(s.tabMemory.MY_OFFERS.slots.map((x) => x.id), ['30', '90'])
})

test('U14 · décision vendeur tardive (accept/reject) ferme proprement sans faux avis de perte de droits', async () => {
  const s = await first()
  s.openDetail = { adId: '1', type: 'AUCTION', data: { ...ad(1, '3'), state: 'AWAITING_DECISION' }, loading: false, error: null }
  s.invalidateAfterMutation('accept', '1')
  assert.equal(s.openDetail, null)
  assert.equal(s.closedNotice, null, 'Fermeture attendue après décision personnelle sans faux avis')
  assert.equal(s.tabMemory.MARKET.slots[0].kind, 'neutral')
})

test('X12/X16 · priorité de la modale de concurrence sur la fermeture générique, Mes offres actualisé et refus d’offre non terminal', async () => {
  const s = init()
  let tradeOpen = true
  const tradeAd = { id: '20', version: '2', type: 'TRADE', state: 'ACTIVE' }
  let offersTabAds = []
  globalThis.replyPage = ({ tab, ids }) => {
    if (ids) return page(tradeOpen ? [tradeAd] : [])
    if (tab === 'MY_OFFERS') return page(offersTabAds)
    return page([tradeAd])
  }
  await s.loadTab('MY_OFFERS', { reset: true })
  assert.equal(s.tabMemory.MY_OFFERS.loaded, true)
  await s.loadTab('MARKET', { reset: true })
  s.saveScrollAnchor('MARKET', { anchorId: '20', anchorOffset: 90, anchorNeighbors: [], scrollY: 320 })

  // 1) trade_offer_create invalidates MY_OFFERS while preserving MARKET anchor/scroll
  offersTabAds = [tradeAd]
  await s.afterTradeMutationSuccess('trade_offer_create', '20')
  assert.equal(s.tabMemory.MY_OFFERS.loaded, false)
  assert.equal(s.tabMemory.MARKET.anchorId, '20')
  assert.equal(s.tabMemory.MARKET.scrollY, 320)
  assert.equal(s.tabMemory.MARKET.slots[0].kind, 'ad')

  // 2) trade_offer_reject NEVER purges an active trade ad!
  await s.afterTradeMutationSuccess('trade_offer_reject', '20')
  assert.equal(s.tabMemory.MARKET.slots[0].kind, 'ad')

  // 3) Closure while editing trade offer gives priority to tradeConcurrencyNotice over generic closedNotice!
  s.openDetail = { adId: '20', type: 'TRADE', data: { ...tradeAd, offers: [], wishes: [], cards: [] }, loading: false, error: null }
  s.setEditingTradeContext({ adId: '20', mode: 'edit', offerId: '99' })
  s.purgeInaccessibleAd('20', { notifyIfOpen: true })
  assert.equal(s.openDetail, null)
  assert.equal(s.closedNotice, null, 'L’avis générique de fermeture ne doit pas doubler la modale de concurrence')
  assert.match(s.tradeConcurrencyNotice ?? '', /n’est plus modifiable/)
  s.dismissTradeConcurrencyNotice()
  assert.equal(s.tradeConcurrencyNotice, null)
})
