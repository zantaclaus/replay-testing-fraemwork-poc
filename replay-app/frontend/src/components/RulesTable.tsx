import type { Rule } from '../api.ts'
import { ruleHits } from '../report.ts'
import Breakable from './Breakable.tsx'
import { CheckIcon } from './icons.tsx'
import styles from './RulesTable.module.css'

// A pattern of up to this many characters stays in one piece, as the design shows it.
const onePiece = 36

// The rules of the comparison, as the report lists them: what each one accepts, why, and how many runs it covered.
export default function RulesTable({ rules }: { rules: Rule[] }) {
  return (
    <table data-component="RulesTable" className={styles.rules}>
      <thead>
        <tr>
          <th scope="col" className={styles.rule}>
            Rule
          </th>
          <th scope="col" className={styles.kind}>
            Kind
          </th>
          <th scope="col" className={styles.status}>
            Status
          </th>
          <th scope="col" className={styles.pattern}>
            Pattern
          </th>
          <th scope="col" className={styles.reason}>
            Reason
          </th>
          <th scope="col" className={styles.hits}>
            Runs hit
          </th>
        </tr>
      </thead>
      <tbody>
        {rules.map((rule) => {
          const hits = ruleHits(rule)
          return (
            <tr key={rule.id}>
              <th scope="row">
                <span className={styles.mono}>{rule.id}</span>
              </th>
              <td>{rule.kind}</td>
              <td>
                {/* An approved rule has a check mark, so that colour is not the only sign. */}
                {rule.status === 'approved' ? (
                  <span className={`${styles.pill} ${styles.approved}`}>
                    <CheckIcon size={11} />
                    approved
                  </span>
                ) : (
                  <span className={`${styles.pill} ${styles.proposed}`}>{rule.status}</span>
                )}
              </td>
              <td>
                {/* A long pattern goes on in the next line after a slash or a colon. So it stays in its column,
                    and does not push the other columns out of the card. */}
                <Breakable
                  text={rule.pattern}
                  after={rule.pattern.length > onePiece ? '/:' : ''}
                  className={styles.mono}
                />
              </td>
              <td>
                {/* A reason can hold a link. It breaks after a slash, as a pattern does. */}
                <Breakable text={rule.reason} after="/" />
              </td>
              <td className={styles[hits.tone]}>{hits.text}</td>
            </tr>
          )
        })}
      </tbody>
    </table>
  )
}
