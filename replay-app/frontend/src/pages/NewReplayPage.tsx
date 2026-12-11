import { useMutation, useQuery } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { getReplay, getSettings, listHandlers, listImages, startReplay } from '../api.ts'
import type { Replay } from '../api.ts'
import { BackIcon, LogoIcon } from '../components/icons.tsx'
import ImagePicker from '../components/ImagePicker.tsx'
import StartBar from '../components/StartBar.tsx'
import TaskHandlerPicker from '../components/TaskHandlerPicker.tsx'
import TimeRangePicker from '../components/TimeRangePicker.tsx'
import { fieldsOf, hintOf, noRange, rangeOf, readyHint, zoneNow } from '../newReplay.ts'
import type { RangeFields } from '../newReplay.ts'
import styles from './NewReplayPage.module.css'

// The time now. It moves on once a minute, so that a page that stays open still knows the current hour.
function useNow(): Date {
  const [now, setNow] = useState(() => new Date())
  useEffect(() => {
    const timer = setInterval(() => setNow(new Date()), 60_000)
    return () => clearInterval(timer)
  }, [])
  return now
}

// What every form of the page has: the link back to Replays and the title.
function Page({ title, children }: { title: string; children: ReactNode }) {
  return (
    <main className={styles.page}>
      <Link to="/" className={styles.back}>
        <BackIcon size={14} />
        Replays
      </Link>
      <h1 className={styles.title}>{title}</h1>
      {children}
    </main>
  )
}

// The three steps and the Start bar. `again` is the replay whose task handler and time range are kept.
// `notice` is a line for the user above the steps.
function NewReplayForm({ again, notice }: { again: Replay | null; notice: string | null }) {
  const navigate = useNavigate()
  const now = useNow()
  const settings = useQuery({ queryKey: ['settings'], queryFn: getSettings, staleTime: Infinity })
  const images = useQuery({ queryKey: ['images'], queryFn: listImages })

  // Nothing is picked for the user. The App cannot know which image the user wants to try.
  const [reference, setReference] = useState<string | null>(null)
  const [handler, setHandler] = useState<string | null>(again === null ? null : again.handler)
  const [fields, setFields] = useState<RangeFields>(again === null ? noRange : fieldsOf(again.from, again.to))

  const image = images.data?.find((found) => found.reference === reference) ?? null
  const handlers = useQuery({
    queryKey: ['handlers', image?.reference, image?.digest],
    queryFn: () => listHandlers(image === null ? '' : image.reference),
    enabled: image !== null,
  })
  const known = image === null ? undefined : handlers.data?.handlers
  const handlerInImage = known !== undefined && handler !== null && known.includes(handler)
  const keptWithoutImage = again !== null && image === null && handler !== null

  const zone = settings.data?.zone
  const zoneTime = zone === undefined ? null : zoneNow(zone, now)
  const range = rangeOf(fields)

  // One press of Start is one replay. A second press does nothing until the App has refused the first one.
  const asked = useRef(false)
  const start = useMutation({
    mutationFn: startReplay,
    onSuccess: (replay) => navigate(`/replays/${replay.id}`),
    onError: () => {
      asked.current = false
    },
  })
  const hint = hintOf({
    imagePicked: image !== null,
    handlers: known,
    handler,
    range,
    maxHours: settings.data?.maxHours,
    currentHour: zoneTime?.currentHour,
  })
  const ready = hint === readyHint

  // A change of the form takes away the answer to the last Start: it was an answer to the form as it was.
  function changed() {
    if (start.isError) start.reset()
  }

  return (
    <Page title={again === null ? 'New replay' : 'Replay again'}>
      {notice !== null && (
        <p className={styles.notice} role="alert">
          {notice}
        </p>
      )}
      {again !== null && (
        <div className={styles.banner}>
          <LogoIcon size={16} strokeWidth={1.8} />
          <span>
            Again from <span className={styles.replayId}>{again.id}</span>. Task handler and time range are kept. Pick
            the new image.
          </span>
        </div>
      )}
      <div className={styles.columns}>
        <div className={styles.steps}>
          <ImagePicker
            images={images.data}
            failure={images.data === undefined && images.isError ? images.error.message : null}
            picked={image}
            onPick={(picked) => {
              setReference(picked.reference)
              changed()
            }}
          />
          <TaskHandlerPicker
            imagePicked={image !== null}
            handlers={known}
            failure={known === undefined && handlers.isError ? handlers.error.message : null}
            handler={handler}
            kept={again !== null}
            onPick={(picked) => {
              setHandler(picked)
              changed()
            }}
          />
          <TimeRangePicker
            fields={fields}
            zone={zone}
            lastDay={zoneTime?.today}
            reached={handlerInImage || keptWithoutImage}
            onChange={(next) => {
              setFields(next)
              changed()
            }}
          />
        </div>
        <StartBar
          image={image}
          handler={handlerInImage || keptWithoutImage ? handler : null}
          range={range !== null && range.hours > 0 ? range : null}
          zone={zone}
          hint={start.isPending || start.isSuccess ? 'Starting…' : hint}
          failure={start.isError ? start.error.message : null}
          canStart={ready && !start.isPending && !start.isSuccess}
          onStart={() => {
            if (image !== null && handler !== null && range !== null && ready && !asked.current) {
              asked.current = true
              start.mutate({ image: image.reference, handler, from: range.from, to: range.to })
            }
          }}
        />
      </div>
    </Page>
  )
}

// "Replay again": the form with the task handler and the time range of one replay.
function ReplayAgain({ id }: { id: string }) {
  const status = useQuery({ queryKey: ['replay', id], queryFn: () => getReplay(id) })

  if (status.data !== undefined) return <NewReplayForm key={status.data.replay.id} again={status.data.replay} notice={null} />
  // Without the replay there is nothing to keep, so the user gets the empty form and the reason.
  if (status.isError) return <NewReplayForm again={null} notice={status.error.message} />
  return (
    <Page title="Replay again">
      <p className={`card ${styles.loading}`}>Loading the replay…</p>
    </Page>
  )
}

// The page New replay. With ?again=<replay id> in its address, it is "Replay again" of that replay.
export default function NewReplayPage() {
  const [parameters] = useSearchParams()
  const againId = parameters.get('again')
  return againId === null || againId === '' ? <NewReplayForm again={null} notice={null} /> : <ReplayAgain id={againId} />
}
