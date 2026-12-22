export async function getJson(path) {
  const response = await fetch(path)
  if (!response.ok) throw new Error(`${path} answered ${response.status}`)
  return response.json()
}

// /chat streams Server-Sent Events from a POST, which EventSource can't send, so the stream is read by hand
export async function ask(question, onTool) {
  const response = await fetch('/chat', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
    body: JSON.stringify({ question }),
  })
  if (!response.ok) throw new Error(`The agent answered ${response.status}`)
  const reader = response.body.pipeThrough(new TextDecoderStream()).getReader()
  let buffer = ''
  let answer = null
  for (;;) {
    const { value, done } = await reader.read()
    if (done) break
    buffer += value
    const events = buffer.split(/\r?\n\r?\n/)
    buffer = events.pop()
    for (const event of events) {
      const name = event.match(/^event:(.*)$/m)?.[1].trim()
      const data = event.match(/^data:(.*)$/m)?.[1]
      if (!data) continue
      if (name === 'tool') onTool(JSON.parse(data).name)
      if (name === 'answer') answer = JSON.parse(data)
    }
  }
  if (!answer) throw new Error('The agent sent no answer')
  return answer
}
