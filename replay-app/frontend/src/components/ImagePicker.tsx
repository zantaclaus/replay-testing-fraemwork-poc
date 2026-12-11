import { useState } from 'react'
import type { Image } from '../api.ts'
import { fullTime, shortDigest } from '../format.ts'
import { matchesSearch } from '../newReplay.ts'
import form from './form.module.css'
import { SearchIcon } from './icons.tsx'
import styles from './ImagePicker.module.css'
import RadioMark from './RadioMark.tsx'
import StepCard from './StepCard.tsx'

// Step 1 of New replay: the images of the registry, the newest first, and a search box over them.
// `images` is not there while the App loads the list. `failure` is why the App could not give it.
export default function ImagePicker({
  images,
  failure,
  picked,
  onPick,
}: {
  images: Image[] | undefined
  failure: string | null
  picked: Image | null
  onPick: (image: Image) => void
}) {
  const [search, setSearch] = useState('')
  const shown = images?.filter((image) => matchesSearch(image, search)) ?? []

  return (
    <StepCard name="ImagePicker" number={1} title="Image" reached>
      <label className={styles.search}>
        <span className={form.hidden}>Search images</span>
        <SearchIcon size={16} className={styles.searchIcon} />
        <input
          className={`${form.field} ${styles.searchField}`}
          type="search"
          placeholder="Search by name, tag or digest"
          value={search}
          onChange={(event) => setSearch(event.target.value)}
        />
      </label>
      <div role="radiogroup" aria-label="Image" className={styles.list}>
        {shown.map((image) => {
          const isPicked = picked !== null && picked.reference === image.reference
          return (
            <label
              key={`${image.reference} ${image.digest}`}
              className={isPicked ? `${form.option} ${form.picked} ${styles.image}` : `${form.option} ${styles.image}`}
            >
              <input
                className={form.radio}
                type="radio"
                name="image"
                checked={isPicked}
                onChange={() => onPick(image)}
              />
              <RadioMark picked={isPicked} />
              {/* The spaces keep the four texts apart when a screen reader reads the row as one name. */}
              <span className={styles.name}>{image.repository}</span>{' '}
              <span className={styles.tag}>{image.tag}</span>{' '}
              <span className={styles.pushed}>{fullTime(image.pushedAt)}</span>{' '}
              <span className={styles.digest}>{shortDigest(image.digest)}</span>
            </label>
          )
        })}
        {failure !== null && (
          <p className={`${form.note} ${form.failure} ${styles.note}`} role="alert">
            {failure}
          </p>
        )}
        {failure === null && images === undefined && <p className={`${form.note} ${styles.note}`}>Loading the images…</p>}
        {images?.length === 0 && <p className={`${form.note} ${styles.note}`}>There is no image to replay.</p>}
        {images !== undefined && images.length > 0 && shown.length === 0 && (
          <p className={`${form.note} ${styles.note}`}>No image matches this search.</p>
        )}
      </div>
    </StepCard>
  )
}
