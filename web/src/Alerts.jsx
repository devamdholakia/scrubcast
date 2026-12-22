import { useEffect, useState } from 'react'
import { getJson } from './api.js'

// Alerts are written for Discord, where **name** is bold
function Message({ text }) {
  return text.split('\n').map((line, i) => (
    <p key={i}>{line.split(/\*\*(.+?)\*\*/).map((part, j) => (j % 2 ? <strong key={j}>{part}</strong> : part))}</p>
  ))
}

export default function Alerts() {
  const [alerts, setAlerts] = useState(null)

  useEffect(() => {
    getJson('/api/alerts').then(setAlerts).catch(() => setAlerts([]))
  }, [])

  return (
    <section className="alerts">
      <h2>Recent alerts</h2>
      {alerts?.length === 0 && <p className="muted">No alerts in the last 14 days.</p>}
      {alerts?.map((alert, i) => (
        <article key={i}>
          <span className="muted small">{alert.sentAt}</span>
          <Message text={alert.message} />
        </article>
      ))}
    </section>
  )
}
