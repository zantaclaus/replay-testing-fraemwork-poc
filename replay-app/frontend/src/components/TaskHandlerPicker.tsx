import form from './form.module.css'
import { NothingIcon } from './icons.tsx'
import RadioMark from './RadioMark.tsx'
import StepCard from './StepCard.tsx'
import styles from './TaskHandlerPicker.module.css'

// Step 2 of New replay: the task handlers of the picked image. The list comes from the image itself.
// `handlers` is not there while the App looks for them. `failure` is why the App could not give them.
// `kept` says that the task handler comes from the replay that is replayed again.
export default function TaskHandlerPicker({
  imagePicked,
  handlers,
  failure,
  handler,
  kept,
  onPick,
}: {
  imagePicked: boolean
  handlers: string[] | undefined
  failure: string | null
  handler: string | null
  kept: boolean
  onPick: (handler: string) => void
}) {
  const keptWithoutImage = kept && !imagePicked && handler !== null
  const known = imagePicked ? handlers : undefined
  const handlerInImage = known !== undefined && handler !== null && known.includes(handler)

  return (
    <StepCard name="TaskHandlerPicker" number={2} title="Task handler" reached={imagePicked}>
      {!imagePicked && !keptWithoutImage && (
        <p className={form.note}>Pick an image first. The list comes from the image.</p>
      )}
      {keptWithoutImage && (
        <div className={styles.kept}>
          <span className={styles.keptHandler}>
            <RadioMark picked />
            <span className={styles.keptName}>{handler}</span>
          </span>
          <span className={styles.keptNote}>Kept from the replay. The new image must have it.</span>
        </div>
      )}
      {imagePicked && failure !== null && (
        <p className={`${form.note} ${form.failure}`} role="alert">
          {failure}
        </p>
      )}
      {imagePicked && failure === null && known === undefined && (
        <p className={form.note}>Looking for the task handlers of this image…</p>
      )}
      {known?.length === 0 && (
        <div className={styles.nothing}>
          <NothingIcon size={20} className={styles.nothingIcon} />
          <div>
            <div className={styles.nothingTitle}>This image has no task handler</div>
            <div className={styles.nothingText}>Pick another image.</div>
          </div>
        </div>
      )}
      {known !== undefined && known.length > 0 && (
        <>
          <div role="radiogroup" aria-label="Task handler" className={styles.list}>
            {known.map((name) => {
              const isPicked = handlerInImage && name === handler
              return (
                <label
                  key={name}
                  className={
                    isPicked ? `${form.option} ${form.picked} ${styles.handler}` : `${form.option} ${styles.handler}`
                  }
                >
                  <input
                    className={form.radio}
                    type="radio"
                    name="handler"
                    checked={isPicked}
                    onChange={() => onPick(name)}
                  />
                  <RadioMark picked={isPicked} />
                  <span className={styles.name}>{name}</span>
                </label>
              )
            })}
          </div>
          {handler !== null && !handlerInImage && (
            <p className={styles.missing}>{`${handler} is not in this image. Pick one of these.`}</p>
          )}
        </>
      )}
    </StepCard>
  )
}
