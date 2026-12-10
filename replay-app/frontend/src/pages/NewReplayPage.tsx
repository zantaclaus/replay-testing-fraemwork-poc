import { useMutation, useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import type { FormEvent } from 'react'
import { useNavigate } from 'react-router'
import { getSettings, listHandlers, listImages, startReplay } from '../api.ts'
import { count, localTime, shortDigest } from '../format.ts'

// The day before today in the production zone: from 00:00 to 00:00. An input holds a time like 2026-12-01T00:00.
function yesterday(zone: string): { from: string; to: string } {
  // The Canadian form of a date is 2026-12-01, which is the form the inputs need.
  const today = new Intl.DateTimeFormat('en-CA', { timeZone: zone }).format(new Date())
  const before = new Date(Date.parse(`${today}T00:00:00Z`) - 24 * 60 * 60 * 1000).toISOString().slice(0, 10)
  return { from: `${before}T00:00`, to: `${today}T00:00` }
}

function hoursBetween(from: string, to: string): number {
  return (Date.parse(`${to}:00Z`) - Date.parse(`${from}:00Z`)) / (60 * 60 * 1000)
}

export default function NewReplayPage() {
  const navigate = useNavigate()
  const settings = useQuery({ queryKey: ['settings'], queryFn: getSettings })
  const images = useQuery({ queryKey: ['images'], queryFn: listImages })

  // Until the user picks, the newest image is taken, and so is the only task handler of an image.
  const [pickedImage, setPickedImage] = useState<string | null>(null)
  const image = pickedImage ?? images.data?.[0]?.reference ?? ''
  const handlers = useQuery({
    queryKey: ['handlers', image],
    queryFn: () => listHandlers(image),
    enabled: image !== '',
  })
  const [pickedHandler, setPickedHandler] = useState<string | null>(null)
  const onlyHandler = handlers.data?.handlers.length === 1 ? handlers.data.handlers[0] : null
  const handler = pickedHandler ?? onlyHandler ?? ''

  const [pickedRange, setPickedRange] = useState<{ from: string; to: string } | null>(null)
  const zone = settings.data?.zone ?? 'UTC'
  const range = pickedRange ?? yesterday(zone)
  const hours = hoursBetween(range.from, range.to)

  const start = useMutation({
    mutationFn: startReplay,
    onSuccess: (replay) => navigate(`/replays/${replay.id}`),
  })

  function submit(event: FormEvent) {
    event.preventDefault()
    start.mutate({ image, handler, from: range.from, to: range.to })
  }

  return (
    <>
      <h1>New replay</h1>
      <form onSubmit={submit}>
        <fieldset>
          <legend>1. Image</legend>
          {images.isPending && <p>Loading the images…</p>}
          {images.isError && <p className="error">{images.error.message}</p>}
          {images.data?.length === 0 && <p>There is no image to replay.</p>}
          {images.data !== undefined && images.data.length > 0 && (
            <select
              aria-label="Image"
              value={image}
              onChange={(event) => {
                setPickedImage(event.target.value)
                setPickedHandler(null)
              }}
            >
              {images.data.map((option) => (
                <option key={option.reference} value={option.reference}>
                  {option.reference} · pushed {localTime(option.pushedAt)} · {shortDigest(option.digest)}
                </option>
              ))}
            </select>
          )}
        </fieldset>

        <fieldset>
          <legend>2. Task handler</legend>
          {image === '' && <p>Pick an image first.</p>}
          {image !== '' && handlers.isPending && <p>Looking for the task handlers in this image…</p>}
          {handlers.isError && <p className="error">{handlers.error.message}</p>}
          {handlers.data?.handlers.length === 0 && <p>This image has no task handler that can be replayed.</p>}
          {handlers.data?.handlers.map((name) => (
            <label key={name} className="choice">
              <input
                type="radio"
                name="handler"
                value={name}
                checked={handler === name}
                onChange={() => setPickedHandler(name)}
              />
              {name}
            </label>
          ))}
        </fieldset>

        <fieldset>
          <legend>3. Time range</legend>
          <label>
            From
            <input
              type="datetime-local"
              step={3600}
              required
              value={range.from}
              onChange={(event) => setPickedRange({ from: event.target.value, to: range.to })}
            />
          </label>
          <label>
            To
            <input
              type="datetime-local"
              step={3600}
              required
              value={range.to}
              onChange={(event) => setPickedRange({ from: range.from, to: event.target.value })}
            />
          </label>
          <p>
            <small>
              Times are in {zone}. Use full hours. &quot;To&quot; is the hour after the last one. A range can be
              {settings.data === undefined ? ' 14 days' : ` ${count(settings.data.maxHours / 24)} days`} at most.
              {Number.isFinite(hours) && hours > 0 && ` This range is ${count(hours)} ${hours === 1 ? 'hour' : 'hours'}.`}
            </small>
          </p>
        </fieldset>

        {start.isError && <p className="error">{start.error.message}</p>}
        <button type="submit" disabled={image === '' || handler === '' || start.isPending}>
          {start.isPending ? 'Starting…' : 'Start replay'}
        </button>
      </form>
    </>
  )
}
