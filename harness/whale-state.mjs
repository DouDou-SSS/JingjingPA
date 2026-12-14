// The desktop owns tool execution. Only a short-lived display hint leaves the host.
export function phaseOf(records) {
  const open = new Set()
  let active = false
  for (const {event: {type, data}} of records) {
    if (type === 'turn/start' || type === 'turn/end') {
      open.clear()
      active = type === 'turn/start'
    } else if (type === 'tool/call' && typeof data.callId === 'string') {
      active = true
      open.add(data.callId)
    } else if (type === 'tool/result') {
      open.delete(data.message?.toolCallId)
    } else if (type === 'user/message' || type === 'assistant/message') {
      active = true
    }
  }
  return open.size ? 'working' : active ? 'thinking' : 'idle'
}

export async function activity(controller, sessionId, signal) {
  const current = await controller.state({ sessionId }, signal)
  if (!current.running) return 'idle'
  const { records } = await controller.events({
    address: {kind: 'session', sessionId}, maxMessages: 24,
  }, signal)
  return phaseOf(records)
}
