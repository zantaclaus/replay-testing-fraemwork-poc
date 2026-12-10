import type { Counts, Report } from '../api.ts'
import { count, hourKey, share, verdictRows, verdictWord, verdictWords } from '../format.ts'

// The report of a replay that is done, in the plain look: the design of the report is not built yet.
// Its styles are in styles/plain.css.

function VerdictTable({ counts }: { counts: Counts }) {
  return (
    <table>
      <thead>
        <tr>
          <th>Verdict</th>
          <th className="number">Runs</th>
          <th className="number">Share</th>
        </tr>
      </thead>
      <tbody>
        {verdictRows(counts).map((row) => (
          <tr key={row.verdict}>
            <td>{verdictWords[row.verdict]}</td>
            <td className="number">{count(row.runs)}</td>
            <td className="number">{share(row.runs, counts.runs)}</td>
          </tr>
        ))}
        <tr>
          <th>All recorded runs</th>
          <th className="number">{count(counts.runs)}</th>
          <th className="number" />
        </tr>
      </tbody>
    </table>
  )
}

export default function PlainReport({ totals, report }: { totals: Counts; report: Report | null }) {
  return (
    <section className="plain">
      <h2>Report</h2>
      <VerdictTable counts={totals} />
      {report !== null && (
        <>
          <h3>Runs that are not a Match, by reason</h3>
          {report.groups.length === 0 && <p>Every recorded run is a Match.</p>}
          {report.groups.length > 0 && (
            <table>
              <thead>
                <tr>
                  <th>Verdict</th>
                  <th>Reason</th>
                  <th className="number">Runs</th>
                  <th className="number">Share</th>
                  <th>First hour</th>
                  <th>Last hour</th>
                </tr>
              </thead>
              <tbody>
                {report.groups.map((group) => (
                  <tr key={`${group.verdict} ${group.reasonKind} ${group.reason}`}>
                    <td>{verdictWord(group.verdict)}</td>
                    <td>
                      {group.reason}
                      <br />
                      <small>{group.reasonKind}</small>
                    </td>
                    <td className="number">{count(group.runs)}</td>
                    <td className="number">{share(group.share, 1)}</td>
                    <td>{hourKey(group.firstHour)}</td>
                    <td>{hourKey(group.lastHour)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          <h3>Coverage</h3>
          <p>
            Verdict: {report.coverage.verdict}
            {report.coverage.why.length > 0 && ` (${report.coverage.why.join('; ')})`}.
            {report.coverage.measured &&
              ` The replay reached ${count(report.coverage.coveredLines)} of ${count(report.coverage.lines)} lines.`}
          </p>
          <p>
            <a href={report.page} target="_blank" rel="noreferrer">
              Open the full report
            </a>
          </p>
        </>
      )}
    </section>
  )
}
