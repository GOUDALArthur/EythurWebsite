import { test } from 'node:test'
import assert from 'node:assert/strict'
import { registerHooks } from 'node:module'
import { readFileSync } from 'node:fs'
import { createPinia, setActivePinia } from 'pinia'

registerHooks({
  resolve(s, c, next) {
    if (s.includes('/supabase')) return { shortCircuit:true, url:'data:text/javascript,export const supabase=globalThis.source' }
    if (s.startsWith('@/')) s = new URL('../src/'+s.slice(2), import.meta.url).href
    if (/\/(stockIntent|api|exactInteger|authStore)$/.test(s)) s += '.ts'
    return next(s,c)
  },
  load(url,c,next) {
    if (!url.endsWith('/api.ts')) return next(url,c)
    return {shortCircuit:true,format:'module-typescript',source:readFileSync(new URL(url),'utf8').replace('import.meta.env.VITE_API_BASE_URL',"'http://127.0.0.1'")}
  }
})
let session, change
globalThis.source={auth:{
  async getSession(){return {data:{session}}},
  onAuthStateChange(fn){change=fn},
  async signOut(){login(null)}
}}
const storage=new Map()
globalThis.sessionStorage={getItem:k=>storage.get(k),setItem:(k,v)=>storage.set(k,v),removeItem:k=>storage.delete(k)}
setActivePinia(createPinia())
const auth=(await import('../src/modules/auth/stores/authStore.ts')).useAuthStore()
await auth.initializeAuth()
function login(id){session=id?{user:{id},access_token:crypto.randomUUID()}:null; change('SIGNED_IN',session)}
const {openBooster}=await import('../src/modules/inazuma-tcg/services/boosterService.ts')
const {learnTechnique}=await import('../src/modules/inazuma-tcg/services/userCardService.ts')
for(const [name,act] of Object.entries({open:()=>openBooster(1),learn:()=>learnTechnique('A',1,2)})){
  for(const mode of ['switch','logout','before','401','renew','business','ABA','ABA-loss','forbidden']){
    test(name+' '+mode,async()=>{
      storage.clear()
      login('A')
      const calls=[]
      globalThis.fetch=async(url,{headers})=>{
        assert.equal(headers.Authorization,session ? 'Bearer '+session.access_token : undefined)
        calls.push([session?.user.id ?? 'anonymous',new URL(url).searchParams.get('operationId')])
        if(calls.length===1){
          if(mode==='forbidden') return new Response('{}',{status:403})
          if(mode==='ABA-loss'){login('B');login('A');throw new SyntaxError('lost')}
          if(mode==='business') return new Response('{}',{status:400})
          login(mode==='logout'?null:mode==='renew'?'A':'B')
          if(mode==='401') return new Response('',{status:401})
          if(mode==='ABA'){login('A');return new Response('{}')}
          throw new TypeError('lost after simulated commit')
        }
        return new Response('{}')
      }
      if(mode==='before') session={user:{id:'B'},access_token:crypto.randomUUID()}
      const result=await act().then(()=>true,()=>false)
      console.log({name,mode,calls,keys:[...storage.values()],current:auth.user?.id,result})
      assert.equal(result,mode==='renew')
      assert.equal(calls.length,mode==='before'?0:mode==='renew'?2:1)
      assert.ok(calls.every(([id])=>id==='A'))
      if (mode==='renew') assert.equal(calls[0][1],calls[1][1])
      if(mode==='401') assert.equal(auth.user.id,'B')
      if(['renew','business'].includes(mode)) return assert.equal(storage.size,0)
      const [id]=storage.values()
      assert.ok(id)
      login('A')
      globalThis.fetch=async url=>{calls.push(['A',new URL(url).searchParams.get('operationId')]);return new Response('{}')}
      await act()
      assert.equal(calls.at(-1)[1],id)
      await act()
      assert.notEqual(calls.at(-1)[1],id)
    })
  }
}
