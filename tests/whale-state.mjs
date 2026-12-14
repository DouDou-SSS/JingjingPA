import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { phaseOf, activity } from '../harness/whale-state.mjs'

if (process.argv.includes('--native')) {
  const trace=JSON.parse(readFileSync(0,'utf8'))
  const phases=trace.map((_,i)=>phaseOf(trace.slice(0,i+1)))
  assert(phases.includes('working'),JSON.stringify(trace.map(x=>x.event.type)))
  assert.equal(phases.at(-1),'idle')
  assert(phases.slice(phases.lastIndexOf('working')+1).includes('thinking'))
  console.log('PASS native tool call → working → thinking → idle')
} else {
  const records=[]
  const add=(type,data={})=>records.push({event:{type,data}})
  const controller={state:async()=>({running:true}), events:async()=>({records})}
  add('turn/start')
  add('user/message',{text:'working'})
  assert.equal(await activity(controller,'s'),'thinking')
  add('tool/call',{callId:'a'})
  add('tool/call',{callId:'b'})
  add('tool/result',{message:{toolCallId:'a'}})
  assert.equal(await activity(controller,'s'),'working')
  add('tool/result',{message:{toolCallId:'b'},error:true})
  assert.equal(await activity(controller,'s'),'thinking')
  add('tool/call',{callId:'c'})
  add('turn/end',{reason:{kind:'aborted'}})
  assert.equal(await activity(controller,'s'),'idle')
  add('turn/start')
  controller.state=async()=>({running:false})
  assert.equal(await activity(controller,'s'),'idle')
  console.log('PASS overlap, failed tool, abort and inactive session')
}
