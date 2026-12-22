import { useEffect, useState } from 'react'
import { getJson } from './api.js'

function Chance({ value, label, detail }) {
  return (
    <div className="chance">
      <span className="value">{value == null ? 'n/a' : `${value}%`}</span>
      <span className="label">{label}</span>
      {detail && <span className="detail">{detail}</span>}
    </div>
  )
}

// The tool names the PDF, the page only needs who said it and when
function source(launch) {
  if (!launch.forecastSource) return 'no forecast yet'
  if (launch.forecastSource.startsWith('45th')) return `45th Weather Squadron, issued ${launch.forecastIssued}`
  return `relayed by ${launch.forecastSource}`
}

function Launch({ launch }) {
  return (
    <li className="launch">
      <div className="what">
        <strong>{launch.name}</strong>
        <span>{launch.liftoff}</span>
        <span className="muted">{launch.pad} · {launch.status}</span>
      </div>
      <div className="chances">
        <Chance value={launch.officialViolationPercent} label="official chance of breaking a weather rule" detail={source(launch)} />
        <Chance value={launch.weatherScrubPercent} label="our chance weather scrubs it" detail={launch.basedOn} />
      </div>
    </li>
  )
}

export default function Launches() {
  const [launches, setLaunches] = useState(null)
  const [error, setError] = useState(null)

  useEffect(() => {
    getJson('/api/launches?days=14').then(setLaunches).catch(e => setError(e.message))
  }, [])

  const florida = launches?.filter(l => l.florida) ?? []
  const others = launches?.filter(l => !l.florida) ?? []

  return (
    <section>
      <h2>Florida launches, next 14 days</h2>
      {error && <p className="error">Could not load launches: {error}</p>}
      {!launches && !error && <p className="muted">Loading launches...</p>}
      {launches && florida.length === 0 && <p className="muted">No Florida launches planned in the next 14 days.</p>}
      <ul className="launches">{florida.map(l => <Launch key={l.launchId} launch={l} />)}</ul>
      {others.length > 0 && (
        <details className="others">
          <summary>{others.length} other US launches, no scrub chance because the model covers Florida only</summary>
          <ul>
            {others.map(l => (
              <li key={l.launchId}>
                <strong>{l.name}</strong> <span className="muted">{l.liftoff}, {l.site}</span>
              </li>
            ))}
          </ul>
        </details>
      )}
    </section>
  )
}
