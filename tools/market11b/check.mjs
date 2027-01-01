import {createRequire} from 'node:module'
import {execFileSync} from 'node:child_process'
import {writeFileSync} from 'node:fs'
import {createServer} from 'node:http'
import assert from 'node:assert/strict'
const env=process.env
const {chromium}=createRequire(import.meta.url)(env.PLAYWRIGHT_CORE_PATH)
const browser=await chromium.launch({channel:'msedge'})
const base='http://127.0.0.1:5183'
const api=process.env.VITE_API_BASE_URL+'/inazuma/market'
const trace=[]
const record=(event,data)=>trace.push({time:Date.now(),event,data})
const origins=new Set()
const sql=(cmd,...args)=>JSON.parse(execFileSync('java',['-cp','.;'+env.PG_JAR,'PgE2eHelper',cmd,'55434','bench_auth','bench_tcg',...args],{encoding:'utf8'}))
const denied=createServer((req,res)=>res.end('<html></html>'))
const sleep=ms=>new Promise(r=>setTimeout(r,ms))
async function until(fn){
  for(let i=0;i<200;i++){
    if(await fn())return
    await sleep(100)
  }
  throw Error('Timeout '+fn.toString())
}
async function login(name,gold){
  const page=await browser.newPage()
  page.on('request',req=>origins.add(new URL(req.url()).origin))
  page.on('response',res=>{
    if(res.url().startsWith(api))record(name+' HTTP',[res.request().method(),new URL(res.url()).pathname,res.status()])
  })
  await page.exposeFunction('streamEvent',event=>record(name+' SSE',event))
  await page.addInitScript(()=>{
    const fetchImpl=window.fetch
    window.fetch=async (input,opts)=>{
      if(!String(input.url||input).endsWith('/market/events'))return fetchImpl(input,opts)
      const ctl=new AbortController()
      window.cut=()=>ctl.abort()
      const res=await fetchImpl(input,{...opts,signal:AbortSignal.any([ctl.signal,opts?.signal||input.signal].filter(Boolean))})
      const reader=res.clone().body.pipeThrough(new TextDecoderStream()).getReader()
      ;(async()=>{
        for(;;){
          const {value,done}=await reader.read()
          if(done)break
          for(const [tag] of value.matchAll(/relay_reconnected|ad\.updated|ad\.created|resync/g))await window.streamEvent(tag)
        }
      })().catch(()=>window.streamEvent('closed'))
      return res
    }
  })
  const response=await page.goto(base+'/login?redirect=/inazuma/market')
  assert.ok(response.headers()['content-security-policy'])
  const token=page.waitForResponse(r=>r.url().includes('/auth/v1/token'))
  await page.locator('.card-front input[autocomplete="username"]').fill(name+'@local.invalid')
  await page.locator('.card-front input[autocomplete="current-password"]').fill('local-bench-pass')
  await page.locator('.card-front button[type="submit"]').click()
  await page.waitForURL('**/inazuma/market')
  const balance=page.getByTestId('market-balance')
  record(name+" balance",await balance.innerText())
  await until(async()=> (await balance.textContent({timeout:15000})).replace(/\s/g,'')===String(gold))
  record(name,[page.url(),await balance.innerText()])
  return {page,token:(await (await token).json()).access_token}
}
const mode=process.argv[2]
async function verify(){
  const alpha=mode==='learning'?null:await login('alpha',2000)
  const beta=await login('beta',777)
  if(mode==='learning'){
    const p=beta.page
    p.setDefaultTimeout(10000)
    p.on('response', r=>record('learning HTTP',[new URL(r.url()).pathname,r.status()]))
    p.on('pageerror', e=>record('page error',e.message))
    p.on('response',async r=>{
      if(r.url().includes('appearances'))record('appearances',(await r.json()).map(x=>[x.id,x.modelId]))
    })
    await p.evaluate(()=>document.querySelector('#app').__vue_app__.config.globalProperties.$router.push('/inazuma/collection/me?instance=302'))
    try {
      await p.locator('.technique-container').first().click()
      await p.getByText('x2',{exact:true}).first().waitFor()
      await p.getByRole('button',{name:/Utiliser un manuscrit/}).click()
      // Drop the first successful response after the server has committed.
      await p.evaluate(()=>{
        const send=window.fetch
        window.learnCalls=[]
        window.fetch=async (url,options)=>{
          const res=await send(url,options)
          if(options?.method==='PUT' && String(url).includes('technique-learnings')){
            window.learnCalls.push(String(url))
            if(window.learnCalls.length===1 && res.ok) throw new TypeError('simulated lost response')
          }
          return res
        }
      })
      const response=p.waitForResponse(r=>r.request().method()==='PUT' && r.url().includes('technique-learnings'))
      await p.getByRole('button',{name:'Confirmer'}).click()
      const result=await response
      assert.equal(result.status(),200)
      const receipt=await result.json()
      assert.equal(receipt.newTokenBalance,0)
      await p.getByText('x1',{exact:true}).first().waitFor()
      const calls=await p.evaluate(()=>window.learnCalls)
      assert.equal(calls.length,2)
      assert.equal(calls[0],calls[1])
      record('lost response retried with same key',true)
      const replay=await p.evaluate(async ({url,token})=>{
        const res=await fetch(url,{method:'PUT',headers:{Authorization:'Bearer '+token}})
        return res.json()
      },{url:result.url(),token:beta.token})
      assert.deepEqual(replay,receipt)
      record('receipt replay',receipt)
      const privacy=await p.evaluate(async ({api,token})=>{
        const get=path=>fetch(api.replace('/market','/techniques/cards')+path,{headers:{Authorization:'Bearer '+token}})
        const catalog=await (await get('')).json()
        const other=await get('?userId=44444444-4444-4444-8444-000000000001')
        const own=await (await get('?userId=44444444-4444-4444-8444-000000000002')).json()
        return [catalog.every(x=>!x.quantityObtained && !x.quantityHeld && x.quantityConsumed==null),
          other.status,own[0].quantityConsumed,own[0].quantityBound,own[0].quantityHeld]
      },{api,token:beta.token})
      record('catalogue, third party, consumed, bound, held',privacy)
      assert.deepEqual(privacy,[true,403,1,0,1])
      await p.screenshot({path:env.MARKET_11B_OUT_DIR+'/learning.png'})
    } catch(e) {
      record('diagnostic',await p.locator('body').innerText())
      throw e
    }
    return
  }
  const {page,token}=alpha
  if(mode==='smoke')return
  for(const origin of [base,'http://127.0.0.1:5184']){
    const pre=await fetch(api+'/events',{method:'OPTIONS',headers:{
      Origin:origin,'Access-Control-Request-Method':'GET','Access-Control-Request-Headers':'authorization,last-event-id'
    }})
    const allow=pre.headers.get('access-control-allow-origin')
    record('preflight',[origin,pre.status,allow,pre.headers.get('access-control-allow-headers')])
    assert.equal(allow,origin===base?origin:null)
  }
  const stream=()=>trace.filter(e=>e.event==='alpha HTTP' && e.data[1].endsWith('/events') && e.data[2]===200).length
  await until(()=>stream()===1)
  const sessions=()=>sql('sessions').filter(s=>s.db==='bench_tcg')
  const before=sessions()
  record('sessions',before)
  assert.ok(before.some(s=>s.app==='bench-pool'))
  const pid=before.find(s=>s.app==='bench-relay').pid
  const post=async(path,data)=>{
    const res=await beta.page.evaluate(async({url,token,data})=>{
      const r=await fetch(url,{method:'POST',headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},body:JSON.stringify(data)})
      return [r.status,await r.json()]
    },{url:api+path,token:beta.token,data})
    assert.equal(res[0],200)
    return res[1]
  }
  const {operationId}=await post('/operations',{})
  const pub=await post('/auctions',{operationId,cards:['301'],startingPrice:'25',reservePrice:'100',durationMinutes:60,anonymous:false,autoReject:true})
  assert.equal(pub.ok,true)
  const published=page.locator('[data-ad-id]').filter({hasText:'Gardien Local 11B'})
  await published.waitFor({state:'visible'})
  const id=await published.getAttribute('data-ad-id')
  record('publication',[id,Object.keys(pub)])
  assert.match(id,/^\d+$/)
  const ad=page.locator('[data-ad-id="'+id+'"]')
  const price=ad.getByTestId('ad-price').locator('span:last-child')
  async function rendered(expected){
    await until(async()=>await ad.count()===1 && await price.isVisible() && (await price.innerText()).trim()===String(expected))
    record('render',{id,price:await price.innerText(),count:await ad.count()})
  }
  await rendered(25)
  record('sql',sql('price',id,'35'))
  await rendered(35)
  const start=trace.length
  const mutation=sql('price',id,'55')
  record('barrier',mutation)
  assert.equal(mutation.oldPid,pid)
  await until(()=>trace.slice(start).some(e=>e.event==='alpha SSE'&&e.data==='relay_reconnected'))
  await rendered(55)
  const gap=trace.slice(start)
  const resync=gap.findIndex(e=>e.event==='alpha SSE'&&e.data==='relay_reconnected')
  assert.ok(gap.slice(resync+1).some(e=>e.event==='alpha HTTP'&&e.data[1].endsWith('/ads')&&e.data[2]===200))
  const after=sessions()
  record('sessions',after)
  assert.notEqual(after.find(s=>s.app==='bench-relay').pid,pid)
  assert.equal(stream(),1)
  const last=trace.length
  record('sql',sql('price',id,'75'))
  await rendered(75)
  assert.equal(trace.slice(last).filter(e=>e.event==='alpha SSE'&&e.data==='ad.updated').length,1)
  record('abort HTTP',stream())
  await page.evaluate(()=>window.cut())
  await until(()=>stream()>=2)
  await rendered(75)
  await new Promise(resolve=>denied.listen(5184,'127.0.0.1',resolve))
  const other=await browser.newPage()
  await other.goto('http://127.0.0.1:5184/')
  const blocked=await other.evaluate(async({api,token})=>{
    try{await fetch(api+'/events',{headers:{Authorization:'Bearer '+token}});return false}
    catch{return true}
  },{api,token})
  record('denied 5184',blocked)
  assert.equal(blocked,true)
  record('profiles',sql('snapshot'))
  const end=sessions()
  record('sessions after HTTP',end)
  assert.equal(end.find(s=>s.app==='bench-relay').pid,after.find(s=>s.app==='bench-relay').pid)
}
try{
  await verify()
  assert.deepEqual([...origins].sort(),[base,'http://127.0.0.1:54321',process.env.VITE_BACKEND_URL].sort())
  record('success',mode)
}finally{
  record('origins',[...origins])
  writeFileSync(env.MARKET_11B_OUT_DIR+'/'+mode+'.json',JSON.stringify(trace,null,2))
  denied.close()
  await browser.close()
}
