import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { ref, shallowRef, computed, watch, reactive, effectScope } from 'vue'
import { setImmediate as flush } from 'node:timers/promises'

// Exercise the setup code with Vue's synchronous watchers. No DOM or HTTP here.
function setup(file, dependencies, exposed) {
  const url = new URL('../src/modules/inazuma-tcg/' + file + '.vue', import.meta.url)
  const script = readFileSync(url, 'utf8').split('<script setup lang="ts">')[1].split('</script>')[0]
  const source = stripTypeScriptTypes(script.replace(/^import .*$/gm, ''))
  const empty = () => ({})
  const bindings = {
    ref, shallowRef, computed, watch, onMounted: empty, defineEmits: empty,
    usePlayerStore: empty, usePositionStore: empty, useTeamStore: empty,
    useElementStore: empty, useTechniqueStore: empty, useMarketSignalStore: empty,
    withDefaults: props => props, getImageUrl: String, ...dependencies
  }
  return Function(...Object.keys(bindings), source + '\nreturn {' + exposed + '}')(...Object.values(bindings))
}

for (const view of ['learning', 'opening']) {
  for (const change of ['B', 'ABA', ...(view === 'learning' ? ['card'] : [])]) {
    for (const outcome of ['success','error']) {
      test([view,change,outcome].join(' '), async t => {
        const scope = effectScope()
        t.after(() => scope.stop())
        const auth = reactive({user:{id:'A'}})
        const props = reactive({card:{id:1}})
        const jobs = []
        const alerts = []
        function submit() {
          const job = Promise.withResolvers()
          jobs.push(job)
          return job.promise
        }
        const deps = {
          useAuthStore: () => auth, defineProps: () => props,
          fetchUserData: async () => ({token:5,availableGold:20}),
          fetchBoosters: async () => [], pendingStock: () => null, canSpend: () => true,
          fetchInventoryByPlayerCardId: async () => [{id:10,techniquesLearnt:[]}],
          fetchCardsByTechniqueId: async () => [{id:3, techniqueId:4, quantityLearnable:2}],
          learnTechnique: submit, openBooster: submit, alert: message => alerts.push(message)
        }
        const learning = view === 'learning'
        const ui = scope.run(() => learning
          ? setup('components/PlayerCardDetail', deps, 'openLearningPanel,openLearningConfirmation,confirmTechniqueLearning,userCardId,techniqueCardsForLearning,busy:isLearningTechnique,error:learningError,currentInstance')
          : setup('views/BoostersHome', deps, 'handleOpenBooster,busy:isOpening,error,activeOpeningResult'))
        async function start() {
          await flush()
          if (!learning) return {done:ui.handleOpenBooster({id:1,price:1})}
          ui.userCardId.value = 10
          await ui.openLearningPanel({id:4,learningTokenCost:1})
          ui.openLearningConfirmation(ui.techniqueCardsForLearning.value[0])
          return {done:ui.confirmTechniqueLearning()}
        }
        const first = await start()
        if (change === 'card') props.card = {id:2}
        else {
          auth.user = {id:'B'}
          if (change === 'ABA') auth.user = {id:'A'}
        }
        const next = await start()
        assert.equal(jobs.length,2)
        if (outcome === 'error') jobs[0].reject(new Error('late'))
        else jobs[0].resolve({techniqueLearnt:{id:4,masteryLevel:1}})
        await first.done
        assert.equal(ui.busy.value,true)
        assert.equal(ui.error.value,null)
        assert.deepEqual(alerts,[])
        if (learning) assert.deepEqual(ui.currentInstance.value.techniquesLearnt,[])
        else assert.equal(ui.activeOpeningResult.value,null)
        jobs[1].resolve({})
        await next.done
        assert.equal(ui.busy.value,false)
      })
    }
  }
}
