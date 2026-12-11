import styles from './SettingsList.module.css'

// The settings that the framework ran this replay with, by name.
export default function SettingsList({ settings }: { settings: Record<string, string> }) {
  const names = Object.keys(settings).sort()
  return (
    <section data-component="SettingsList" className={`card ${styles.card}`}>
      <h2 className="card-title">Settings of this replay</h2>
      {names.length > 0 ? (
        <dl className={styles.settings}>
          {names.map((name) => (
            <div key={name} className={styles.setting}>
              <dt>{name}</dt>
              <dd>{settings[name]}</dd>
            </div>
          ))}
        </dl>
      ) : (
        <p className={styles.none}>The report names no setting.</p>
      )}
    </section>
  )
}
