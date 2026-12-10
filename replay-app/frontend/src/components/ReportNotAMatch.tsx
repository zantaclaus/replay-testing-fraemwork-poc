import { useMemo, useState } from 'react'
import type { Report } from '../api.ts'
import { bySize, filterGroups, groupCounts, manyDays } from '../report.ts'
import type { GroupFilter } from '../report.ts'
import GroupFilters from './GroupFilters.tsx'
import GroupList from './GroupList.tsx'
import styles from './ReportNotAMatch.module.css'

// The tab Not a Match: every group of runs that are not a Match, with filters above the list.
export default function ReportNotAMatch({ report, zone }: { report: Report; zone: string }) {
  const [filter, setFilter] = useState<GroupFilter>('all')
  const [search, setSearch] = useState('')
  const [open, setOpen] = useState<ReadonlySet<string>>(new Set())
  const groups = useMemo(() => bySize(report.groups), [report.groups])
  const days = manyDays(report.hours)

  function toggle(key: string) {
    setOpen((before) => {
      const next = new Set(before)
      if (!next.delete(key)) next.add(key)
      return next
    })
  }

  return (
    <div>
      <GroupFilters
        counts={groupCounts(groups)}
        filter={filter}
        onFilter={setFilter}
        search={search}
        onSearch={setSearch}
      />
      <p className={styles.note}>
        A value shows only when its field is on the allowlist. Other fields show their type, like string(20).
      </p>
      <GroupList
        groups={filterGroups(groups, filter, search, days)}
        all={groups.length}
        runs={report.totals.runs}
        zone={zone}
        days={days}
        settings={report.settings}
        open={open}
        onToggle={toggle}
      />
    </div>
  )
}
