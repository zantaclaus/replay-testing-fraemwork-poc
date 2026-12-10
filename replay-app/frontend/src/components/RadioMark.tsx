import form from './form.module.css'

// The circle of a choice, with a dot when the choice is picked. It is drawn in place of a radio button.
export default function RadioMark({ picked }: { picked: boolean }) {
  return (
    <span aria-hidden className={picked ? `${form.mark} ${form.markPicked}` : form.mark}>
      {picked && <span className={form.dot} />}
    </span>
  )
}
