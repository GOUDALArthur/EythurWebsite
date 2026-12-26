// Lot 07 · contrôle A06 sur la reprise du 06. Node 24, depuis la racine du dépôt.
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

for (const mode of ['normal','quota','interdit']) {
  test('A06 · Réponse perdue, stockage '+mode+' et reprise explicite dans le même écran',async t=>{
    const values=new Map()
    const block=()=>{throw new Error('Stockage indisponible')}
    globalThis.sessionStorage={
      getItem:mode==='interdit'?block:k=>values.get(k)??null,
      setItem:mode==='normal'?(k,v)=>values.set(k,v):block,
      removeItem:mode==='interdit'?block:k=>values.delete(k)
    }
    const now=Date.parse('2026-12-26T12:00:00Z')
    globalThis.actor={accountId:'test-'+mode,clockSync:{},serverNowMs:now,updateClock(){}}
    let issued=0, success=0
    const requests=[]
    globalThis.issue=async()=>({
      serverTime:new Date(now).toISOString(), validMinutes:60,
      operationId:'00000000-0000-8000-8000-'+String(++issued).padStart(12,'0')
    })
    globalThis.submit=async(path,body)=>{
      requests.push([path,body])
      if(requests.length===1) throw Error('Réponse perdue après émission')
      return {ok:true}
    }
    const form=useMarketMutation('publish',()=>{success++},()=>{})
    t.after(()=>globalThis.cleanup())
    await form.send('auctions',()=>({
      cards:['12'],durationMinutes:30,anonymous:false,
      startingPrice:'100',reservePrice:'120',autoReject:true
    }))
    assert.equal(requests.length,1)
    assert.equal(success,0)
    assert.equal(form.busy.value,false)
    assert.ok(form.pending.value,'Commande exacte perdue avant toute fermeture. Message affiché : '+form.error.value)
    await form.send()
    assert.equal(issued,1)
    assert.equal(requests.length,2)
    assert.deepEqual(requests[1],requests[0])
    assert.equal(success,1)
    assert.ok(!form.pending.value)
  })
}
