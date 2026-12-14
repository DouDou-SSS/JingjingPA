import { randomUUID } from 'node:crypto'
import { createConnection } from 'node:net'
import { bridgePath } from './bridge.mjs'

export function request(payload) {
  return new Promise((resolve, reject) => {
    const socket = createConnection(bridgePath())
    let output = ''
    socket.setEncoding('utf8')
    socket.setTimeout(35_000, () => socket.destroy(new Error('PA reply timed out')))
    socket.on('connect', () => socket.write(JSON.stringify(payload) + '\n'))
    socket.on('data', chunk => { output += chunk })
    socket.on('error', reject)
    socket.on('end', () => {
      try {
        const result = JSON.parse(output)
        if (!result.ok) throw new Error(result.error)
        resolve(result.value)
      } catch (error) { reject(error) }
    })
  })
}

async function main() {
  const [op, ...args] = process.argv.slice(2)
  if ((op === 'status' || op === 'list' || op === 'setup') && !args.length) return request({ op })
  if ((op === 'init' || op === 'new') && args.length <= 1) {
    const requestId = args[0] ?? randomUUID()
    console.error('requestId=' + requestId)
    return request({ op, requestId })
  }
  if (op === 'send' && args.length >= 2 && args.length <= 3) {
    const [sessionId, text, requestId = randomUUID()] = args
    console.error('requestId=' + requestId)
    return request({ op, sessionId, requestId, text })
  }
  if (['events', 'restrict', 'select'].includes(op) && args.length === 1) return request({ op, sessionId: args[0] })
  if (op === 'wait' && args.length >= 2 && args.length <= 3) {
    return request({ op, sessionId: args[0], afterSeq: Number(args[1]), timeoutMs: Number(args[2] ?? 30_000) })
  }
  throw new Error('Usage: node harness/pa.mjs status | setup | list | select SESSION | init [uuid] | new [uuid] | send SESSION TEXT [uuid] | events SESSION | restrict SESSION | wait SESSION AFTER_SEQ [MILLISECONDS]')
}

if (import.meta.main) {
  try { console.log(JSON.stringify(await main(), null, 2)) }
  catch (error) { console.error(error.message); process.exitCode = 1 }
}
