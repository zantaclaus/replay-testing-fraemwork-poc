import type { Rule } from '../api.ts'
import styles from './ReportRules.module.css'
import RulesTable from './RulesTable.tsx'

// The tab Rules: what the comparison accepts as no Mismatch.
export default function ReportRules({ rules }: { rules: Rule[] }) {
  return (
    <div>
      <p className={styles.note}>
        What the comparison accepts. An approved rule that was never used is a candidate to delete.
      </p>
      {rules.length > 0 ? (
        <div className={`card ${styles.table}`}>
          <RulesTable rules={rules} />
        </div>
      ) : (
        <p className={`card ${styles.none}`}>This replay has no rule. Every difference is a Mismatch.</p>
      )}
    </div>
  )
}
