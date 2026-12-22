import Alerts from './Alerts.jsx'
import Chat from './Chat.jsx'
import Launches from './Launches.jsx'

export default function App() {
  return (
    <main>
      <header>
        <h1>Scrubcast</h1>
        <p>Will weather scrub the next launch from Cape Canaveral or Kennedy Space Center?</p>
      </header>
      <Launches />
      <div className="columns">
        <Chat />
        <Alerts />
      </div>
      <footer>
        The official chance is the 45th Weather Squadron's chance of breaking a launch weather rule. Ours is the chance
        that launch site weather actually scrubs the launch, recalibrated on past Florida launches. Neither is certain.
      </footer>
    </main>
  )
}
