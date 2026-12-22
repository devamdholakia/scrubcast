import { useState } from 'react'
import { ask } from './api.js'

const LOOKUPS = {
  getUpcomingLaunches: 'launch schedule',
  getLaunch: 'launch details',
  getOfficialForecast: 'official forecast',
  getScrubPrediction: 'scrub chance',
  getLaunchHistory: 'launch history',
  searchLaunchKnowledge: 'weather rules',
}

export default function Chat() {
  const [question, setQuestion] = useState('')
  const [turns, setTurns] = useState([])
  const [lookups, setLookups] = useState([])
  const [busy, setBusy] = useState(false)

  async function send(event) {
    event.preventDefault()
    const text = question.trim()
    if (!text || busy) return
    setBusy(true)
    setLookups([])
    setQuestion('')
    try {
      const answer = await ask(text, tool => setLookups(l => [...l, LOOKUPS[tool] ?? tool]))
      setTurns(t => [...t, { question: text, answer }])
    } catch (e) {
      setTurns(t => [...t, { question: text, error: e.message }])
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="chat">
      <h2>Ask</h2>
      {turns.map((turn, i) => (
        <div key={i} className="turn">
          <p className="question">{turn.question}</p>
          {turn.error && <p className="error">{turn.error}</p>}
          {turn.answer && (
            <>
              <p className="answer">{turn.answer.text}</p>
              <p className="muted small">
                {turn.answer.fallback
                  ? 'The AI is off right now, so this is a plain summary.'
                  : turn.answer.grounded
                    ? 'Every number in this answer came from a lookup.'
                    : `Check these numbers, no lookup returned them: ${turn.answer.ungroundedNumbers.join(', ')}`}
              </p>
            </>
          )}
        </div>
      ))}
      {busy && <p className="muted">Looking up {lookups.length ? lookups.join(', ') : '...'}</p>}
      <form onSubmit={send}>
        <input
          value={question}
          onChange={e => setQuestion(e.target.value)}
          placeholder="Will the next Falcon 9 launch go on time?"
          maxLength={500}
          aria-label="Question"
        />
        <button disabled={busy || !question.trim()}>Ask</button>
      </form>
    </section>
  )
}
