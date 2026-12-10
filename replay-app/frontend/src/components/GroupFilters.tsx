import { count } from '../format.ts'
import { groupFilterWord, groupFilters } from '../report.ts'
import type { GroupFilter } from '../report.ts'
import form from './form.module.css'
import styles from './GroupFilters.module.css'
import { SearchIcon, VerdictIcon } from './icons.tsx'

// What narrows the groups: a chip for each verdict with its count of groups, and a search box.
export default function GroupFilters({
  counts,
  filter,
  onFilter,
  search,
  onSearch,
}: {
  counts: Record<GroupFilter, number>
  filter: GroupFilter
  onFilter: (filter: GroupFilter) => void
  search: string
  onSearch: (search: string) => void
}) {
  return (
    <div data-component="GroupFilters" className={styles.filters}>
      <div role="group" aria-label="Verdict" className={styles.chips}>
        {groupFilters.map((key) => (
          <button
            key={key}
            type="button"
            aria-pressed={key === filter}
            className={key === filter ? `${styles.chip} ${styles.on}` : styles.chip}
            onClick={() => onFilter(key)}
          >
            {key !== 'all' && <VerdictIcon verdict={key} size={13} className={styles[key]} />}
            {/* The space is for the name that a screen reader says, like "Mismatch 3". It takes no room. */}
            {`${groupFilterWord(key)} `}
            <span className={styles.count}>{count(counts[key])}</span>
          </button>
        ))}
      </div>
      <label className={styles.search}>
        <span className={form.hidden}>Filter groups</span>
        <SearchIcon size={16} className={styles.searchIcon} />
        <input
          className={`${form.field} ${styles.searchField}`}
          type="search"
          placeholder="Filter by reason, path, rule or hour"
          value={search}
          onChange={(event) => onSearch(event.target.value)}
        />
      </label>
    </div>
  )
}
