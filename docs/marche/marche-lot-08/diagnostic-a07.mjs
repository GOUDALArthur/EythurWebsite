// Lot 08 · Contrôle A07, Node 24, depuis la racine du dépôt. Simule une indisponibilité temporaire de lecture après écriture.
// Aucun réseau ni compte réel. Les dépendances de marketMutation.ts sont simulées.
import test from 'node:test'
import assert from 'node:assert/strict'
import { registerHooks } from 'node:module'
import { pathToFileURL } from 'node:url'
import { resolve } from 'node:path'

const url = pathToFileURL(resolve('frontend/src/modules/inazuma-tcg/utils/marketMutation.ts')).href
const deps = new Map([
  ['vue', 'export const ref=value=>({value}), onBeforeUnmount=fn=>{globalThis.cleanup=fn}'],
  ['../stores/marketStore','export const useMarketStore=()=>globalThis.actor'],
  ['../services/marketService', `
    export const issueMarketOperation = async () => globalThis.issue()
    export const submitMarket = async (path, body) => globalThis.submit(path,body)
  `]
])
const hooks=registerHooks({resolve(name,context,next) {
  if(context.parentURL===url && deps.has(name)) return {
    url:'data:text/javascript;charset=utf-8,'+encodeURIComponent(deps.get(name)), shortCircuit:true
  }
  return next(name,context)
}})
const {useMarketMutation}=await import(url)
hooks.deregister()
for (const mode of ['normal','lecture-interrompue','issue-inconnue']) {
  test('A07 · Fermeture puis retour sur la même enchère · '+mode, async t => {
    const data=new Map(), requests=[]
    let blocked=false, keys=0, success=0
    const now=Date.parse('2026-12-26T17:00:00Z')
    globalThis.sessionStorage={
      getItem(k){if(blocked) throw Error('lecture temporairement indisponible'); return data.get(k)??null},
      setItem(k,v){data.set(k,String(v))},
      removeItem(k){if(blocked) throw Error('suppression temporairement indisponible'); data.delete(k)}
    }
    globalThis.actor={accountId:'test-'+mode,clockSync:{},serverNowMs:now,updateClock(){}}
    globalThis.issue=async()=>({serverTime:new Date(now).toISOString(),validMinutes:60,
      operationId:'00000000-0000-8000-8000-'+String(++keys).padStart(12,'0')})
    globalThis.submit=async(path,body)=>{
      requests.push([path,body])
      assert.ok(data.size>0,'Écriture initiale du stockage requise pour le test')
      if (requests.length===1) {
        blocked=mode!=='normal'
        if(mode==='issue-inconnue') throw Error('Réponse perdue')
      }
      return {ok:true}
    }
    const mount=()=>useMarketMutation('auctions/45',()=>{success++},()=>{})
    const form=mount()
    await form.send('auctions/45/bids',()=>({version:'1',amount:'100',anonymous:false}))
    assert.equal(requests.length,1)
    assert.equal(success,mode==='issue-inconnue'?0:1)
    globalThis.cleanup()
    blocked=false
    const returned=mount()
    t.after(()=>globalThis.cleanup())
    assert.equal(requests.length,1)
    if (mode==='issue-inconnue') {
      assert.ok(returned.pending.value)
      await returned.send()
      assert.deepEqual(requests[0],requests[1])
      assert.equal(success,1)
    }
    assert.equal(Boolean(returned.pending.value),false,'La commande acquittée est à nouveau proposée au renvoi')
    assert.equal(keys,1)
  })
}
