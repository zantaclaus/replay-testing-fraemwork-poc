import { useMemo, useState } from 'react'
import type { Coverage } from '../api.ts'
import { byGaps, filterFiles, firstPlace, gapsNote, listedGaps, placeOfFile, placeOfGap, stepGap } from '../coverage.ts'
import type { Place } from '../coverage.ts'
import CoverageSummary from './CoverageSummary.tsx'
import FileList from './FileList.tsx'
import GapList from './GapList.tsx'
import styles from './ReportCoverage.module.css'
import SourceView from './SourceView.tsx'

// The tab Coverage: how much of the code in scope the replayed runs ran, file by file and line by line.
// It opens on the first gap, because a gap is what an engineer looks for.
export default function ReportCoverage({ coverage }: { coverage: Coverage }) {
  const files = useMemo(() => byGaps(coverage.files), [coverage])
  const gaps = useMemo(() => listedGaps(coverage), [coverage])
  const [search, setSearch] = useState('')
  const [onlyGaps, setOnlyGaps] = useState(false)
  // Where the tab looks. `jump` grows with every step, so that the source goes to the line of a gap again
  // when the reader picks the same gap after scrolling away.
  const [view, setView] = useState<{ place: Place | null; jump: number }>(() => ({
    place: firstPlace(gaps, files),
    jump: 0,
  }))

  if (!coverage.measured) {
    return <p className={`card ${styles.note}`}>Coverage was not measured in this replay.</p>
  }

  const { place, jump } = view
  function go(next: Place | null) {
    setView((now) => ({ place: next, jump: now.jump + 1 }))
  }

  return (
    <div className={styles.tab}>
      <CoverageSummary coverage={coverage} />
      {place === null ? (
        <p className={`card ${styles.note}`}>The report lists no source file.</p>
      ) : (
        <div className={styles.columns}>
          <div className={styles.lists}>
            <FileList
              files={filterFiles(files, search, onlyGaps)}
              open={place.path}
              search={search}
              onSearch={setSearch}
              onlyGaps={onlyGaps}
              onOnlyGaps={setOnlyGaps}
              onOpen={(path) => go(placeOfFile(gaps, path, place))}
            />
            <GapList
              gaps={gaps}
              total={coverage.gapCount}
              note={gapsNote(coverage)}
              picked={place.gap}
              onPick={(gap) => go(placeOfGap(gaps, gap))}
            />
          </div>
          <SourceView
            path={place.path}
            file={files.find((file) => file.path === place.path)}
            line={place.gap === null ? null : gaps[place.gap].line}
            jump={jump}
            canStep={gaps.length > 0}
            onStep={(direction) => go(stepGap(gaps, place, direction))}
          />
        </div>
      )}
    </div>
  )
}
