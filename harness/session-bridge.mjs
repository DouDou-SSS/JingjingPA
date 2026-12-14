import { activity } from './whale-state.mjs'
import { createHash, randomUUID } from 'node:crypto'
import { chmodSync, lstatSync, mkdirSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs'
import { createConnection, createServer } from 'node:net'
import { homedir } from 'node:os'
import { join, resolve } from 'node:path'

const maxRequestBytes = 32_768
const uuid = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/

export function bridgePath() {
  return resolve(process.env.DSH_HOME || join(homedir(), '.dsh'), 'pa-lx04', 'bridge.sock')
}

export function apply(ctx, config = {}) {
  const workspacePath = resolve(config.workspace ?? process.env.PA_LX04_WORKSPACE ?? join(homedir(), 'LX04'))
  const address = bridgePath()
  const directory = resolve(address, '..')
  mkdirSync(directory, { recursive: true, mode: 0o700 })
  const directoryInfo = lstatSync(directory)
  if (!directoryInfo.isDirectory() || directoryInfo.uid !== process.getuid() || (directoryInfo.mode & 0o077)) {
    throw new Error('PA needs a private per-user socket directory')
  }
  const statePath = join(directory, 'state.json')
  let state = { active: null, pending: null, created: {}, selected: [], sent: {} }
  try {
    state = { ...state, ...JSON.parse(readFileSync(statePath, 'utf8')) }
    if (state.workspace !== workspacePath) throw new Error('PA binding is for another workspace')
  } catch (error) {
    if (error.code !== 'ENOENT') throw error
  }

  function save(next) {
    const temporary = join(directory, randomUUID() + '.tmp')
    writeFileSync(temporary, JSON.stringify({ ...next, workspace: workspacePath }) + '\n', {
      mode: 0o600, flag: 'wx', flush: true,
    })
    try { renameSync(temporary, statePath) }
    finally { rmSync(temporary, { force: true }) }
    state = next
  }

  async function setupWorkspace(workspace) {
    if (!workspace || workspace.path !== workspacePath) throw new Error('Unexpected PA workspace')
    const file = join(workspacePath, 'AGENTS.md')
    try {
      writeFileSync(file, readFileSync(new URL('./whale-rules.md', import.meta.url)), {flag: 'wx', mode: 0o600})
    } catch (error) {
      if (error.code !== 'EEXIST') throw error // Never overwrite the owner's instructions.
    }
    if (workspace.title === 'LX04') {
      await ctx.workspaceController.rename({workspaceId: workspace.id, title: '鲸鲸PA'})
    }
  }

  async function workspaceFor(sessionId) {
    const workspace = await ctx.workspaceRegistry.resolveByPath(workspacePath)
    if (!workspace?.sessionIds.includes(sessionId) || ctx.workspaceRegistry.archivedSessionIds.includes(sessionId)) {
      throw new Error('Bound session is missing, archived, or outside 鲸鲸PA')
    }
    return workspace
  }

  function restrict(sessionId) {
    const spec = ctx.permissionPresets.resolve('workspace-write')
    if (spec.sandbox !== 'workspace-write' || spec.approval !== 'ask') {
      throw new Error('The workspace-write preset must require desktop approval')
    }
    const session = ctx.sessions.get(sessionId)
    if (!session) throw new Error('Open the PA session in Desktop before setting its permission')
    ctx.permissionPresets.set(session, 'workspace-write')
  }

  async function checkPermission(sessionId, signal) {
    const projection = await ctx.sessionController.projections({ sessionId }, signal)
    const selected = projection?.kind === 'sequenced' && projection.values.permissions?.currentValue
    if (!selected || !['read-only', 'workspace-write'].includes(selected)) {
      throw new Error('PA needs workspace-write or read-only with desktop approval')
    }
    const spec = ctx.permissionPresets.resolve(selected)
    if (spec.sandbox !== selected || spec.approval !== 'ask') {
      throw new Error('The session preset does not require desktop approval')
    }
  }

  async function listSessions(signal) {
    const workspace = await ctx.workspaceRegistry.resolveByPath(workspacePath)
    if (!workspace) return { active: null, sessions: [] }
    const { items } = await ctx.sessionController.list({}, signal)
    const summaries = new Map(items.map(item => [item.sessionId, item]))
    const archived = new Set(ctx.workspaceRegistry.archivedSessionIds)
    const sessions = workspace.sessionIds.map(sessionId => {
      const item = summaries.get(sessionId)
      return { sessionId, title: item?.projections?.values?.title ?? null, updatedAt: item?.updatedAt ?? null,
        archived: archived.has(sessionId), available: !!item && item.origin !== 'subagent' }
    })
    sessions.sort((a, b) => Number(a.archived) - Number(b.archived) || (b.updatedAt ?? 0) - (a.updatedAt ?? 0))
    return { workspaceId: workspace.id, active: state.active, sessions }
  }

  async function create(kind, requestId) {
    if (typeof requestId !== 'string' || !uuid.test(requestId)) throw new Error('A request UUID is required')
    if (Object.hasOwn(state.created, requestId)) {
      const sessionId = state.created[requestId]
      const workspace = await workspaceFor(sessionId)
      return { sessionId, workspaceId: workspace.id, active: sessionId === state.active, replay: true }
    }
    if (kind === 'init' && state.active) {
      const workspace = await workspaceFor(state.active)
      return { sessionId: state.active, workspaceId: workspace.id, active: true, replay: true }
    }
    if (kind === 'new' && !state.active) throw new Error('Initialize 鲸鲸PA first')
    if (state.pending && (state.pending.requestId !== requestId || state.pending.kind !== kind)) {
      throw new Error('Retry the interrupted creation using request ID ' + state.pending.requestId)
    }
    if (!state.pending) save({ ...state, pending: { kind, requestId, sessionId: 'session-' + randomUUID() } })
    mkdirSync(workspacePath, { recursive: true })
    const { workspace } = await ctx.workspaceController.create({ path: workspacePath })
    const sessionId = state.pending.sessionId
    const currentWorkspace = ctx.workspaceRegistry.get(workspace.workspaceId)
    await setupWorkspace(currentWorkspace)
    if (!currentWorkspace.sessionIds.includes(sessionId)) {
      const created = await ctx.sessionController.create({ workspaceId: workspace.workspaceId, sessionId })
      if (created.sessionId !== sessionId) throw new Error('Harness returned an unexpected session ID')
    }
    await workspaceFor(sessionId)
    restrict(sessionId)
    save({ ...state, active: sessionId, pending: null, created: { ...state.created, [requestId]: sessionId } })
    return { sessionId, workspaceId: workspace.workspaceId, active: true, replay: false }
  }

  async function dispatch(request, signal) {
    const { op, requestId, sessionId, text, afterSeq, timeoutMs } = request
    if (op === 'status') {
      const workspace = await ctx.workspaceRegistry.resolveByPath(workspacePath).catch(error => {
        if (error.code === 'ENOENT') return undefined
        throw error
      })
      return { workspacePath, workspaceTitle: workspace?.title ?? null, workspaceId: workspace?.id ?? null, sessionIds: workspace?.sessionIds ?? [],
        active: state.active, pending: state.pending }
    }
    if (op === 'activity') {
      const id = state.active
      if (request.view !== 'whale' || !id || state.pending) return {phase: 'idle'}
      await workspaceFor(id)
      const phase = await activity(ctx.sessionController, id, signal)
      return {phase: state.active === id && !state.pending ? phase : 'idle'}
    }
    if (op === 'setup') {
      if (state.pending || !state.active) throw new Error('Check existing PA binding')
      await setupWorkspace(await workspaceFor(state.active))
      return {configured: true}
    }
    if (op === 'init' || op === 'new') return create(op, requestId)
    if (op === 'list') return listSessions(signal)
    if (typeof sessionId !== 'string' || !sessionId) throw new Error('Explicit PA session ID required')
    await workspaceFor(sessionId)
    if (op === 'select') {
      if (state.pending) throw new Error('Previous session creation needs recovery')
      const { sessions } = await listSessions(signal)
      if (!sessions.some(item => item.sessionId === sessionId && item.available && !item.archived)) {
        throw new Error('Session is not available to continue from PA')
      }
      await checkPermission(sessionId, signal)
      signal.throwIfAborted()
      const workspace = await workspaceFor(sessionId)
      signal.throwIfAborted()
      if (sessionId !== state.active) {
        const selected = state.selected.includes(sessionId) ? state.selected : [...state.selected, sessionId]
        save({ ...state, active: sessionId, selected })
      }
      return { sessionId, workspaceId: workspace.id, active: true }
    }
    if (!Object.values(state.created).includes(sessionId) && !state.selected.includes(sessionId)) {
      throw new Error('Explicit PA session ID required')
    }
    if (op === 'restrict') {
      const current = await ctx.sessionController.state({ sessionId }, signal)
      if (current.running || current.queue?.length) throw new Error('Wait for the active session work to stop')
      restrict(sessionId)
      return { sessionId, preset: 'workspace-write' }
    }
    if (op === 'send') {
      if (sessionId !== state.active) throw new Error('鲸鲸PA has switched sessions. Review the target before resending')
      if (typeof requestId !== 'string' || !uuid.test(requestId)) throw new Error('A request UUID is required')
      if (typeof text !== 'string' || !text.trim()) throw new Error('Text is required')
      await checkPermission(sessionId, signal)
      const fingerprint = createHash('sha256').update(text).digest('hex')
      let previous = state.sent[requestId]
      if (previous && (previous.sessionId !== sessionId || previous.fingerprint !== fingerprint)) {
        throw new Error('Request ID was already used with a different session or message')
      }
      if (!previous) {
        const { cursor } = await ctx.sessionController.state({ sessionId }, signal)
        previous = { sessionId, fingerprint, afterSeq: cursor }
        save({ ...state, sent: { ...state.sent, [requestId]: previous } })
      }
      const receipt = await ctx.sessionController.prompt({
        sessionId, requestId, mode: 'queue', content: [{ type: 'text', text }],
        clientTimeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
      }, signal)
      return { sessionId, requestId, afterSeq: previous.afterSeq, ...receipt }
    }
    if (op === 'wait') {
      if (!Number.isSafeInteger(afterSeq) || afterSeq < -1 ||
          !Number.isSafeInteger(timeoutMs) || timeoutMs < 1 || timeoutMs > 30_000) {
        throw new Error('Specify an event cursor and a wait of 1 to 30,000 ms')
      }
      const result = await ctx.sessionController.wait({ sessionId, afterSeq, timeoutMs, maxMessages: 24 }, signal)
      return { sessionId, ...result }
    }
    if (op === 'events') {
      const { beforeSeq, throughSeq, maxMessages } = request
      if (beforeSeq !== undefined && (!Number.isSafeInteger(beforeSeq) || beforeSeq < 1) ||
          throughSeq !== undefined && (!Number.isSafeInteger(throughSeq) || throughSeq < 0) ||
          maxMessages !== undefined && (!Number.isSafeInteger(maxMessages) || maxMessages < 1 || maxMessages > 50)) {
        throw new Error('Invalid PA history page bounds')
      }
      return ctx.sessionController.events({
        address: { kind: 'session', sessionId }, beforeSeq, throughSeq, maxMessages,
      }, signal)
    }
    throw new Error('Unknown PA operation')
  }

  let pending = Promise.resolve()
  const sockets = new Set()
  const server = createServer(socket => {
    sockets.add(socket)
    const abort = new AbortController()
    socket.on('close', () => { sockets.delete(socket); abort.abort() })
    socket.on('error', () => socket.destroy())
    socket.setTimeout(35_000, () => socket.destroy())
    socket.setEncoding('utf8')
    let buffer = ''
    function reply(value) { if (!socket.destroyed) socket.end(JSON.stringify(value) + '\n') }
    function handle(chunk) {
      buffer += chunk
      if (Buffer.byteLength(buffer) > maxRequestBytes) {
        socket.off('data', handle)
        reply({ ok: false, error: 'PA request is too large' })
        return
      }
      const end = buffer.indexOf('\n')
      if (end < 0) return
      socket.off('data', handle)
      let request
      try { request = JSON.parse(buffer.slice(0, end)) }
      catch { reply({ ok: false, error: 'Malformed PA request' }); return }
      const run = async () => {
        abort.signal.throwIfAborted()
        return dispatch(request, abort.signal)
      }
      const read = request?.op === 'wait' || request?.op === 'events' || request?.op === 'activity'
      const result = read ? run() : pending.then(run)
      if (!read) pending = result.catch(() => {})
      result.then(value => reply({ ok: true, value }), error => reply({
        ok: false, code: error.code, error: error.message || 'PA operation failed',
      }))
    }
    socket.on('data', handle)
  })

  let disposed = false
  function listen() {
    if (!disposed) server.listen(address, () => chmodSync(address, 0o600))
  }
  server.on('error', error => ctx.logger.error('PA local socket: %s', error.message))
  try {
    if (!lstatSync(address).isSocket()) throw new Error('PA socket path is occupied')
    const probe = createConnection(address)
    probe.once('connect', () => { probe.destroy(); ctx.logger.error('PA socket is already in use') })
    probe.once('error', error => {
      if (disposed) return
      if (error.code !== 'ECONNREFUSED') { ctx.logger.error('PA socket probe: %s', error.message); return }
      rmSync(address)
      listen()
    })
  } catch (error) {
    if (error.code !== 'ENOENT') throw error
    listen()
  }
  ctx.effect(() => () => {
    disposed = true
    for (const socket of sockets) socket.destroy()
    server.close()
  })
}
