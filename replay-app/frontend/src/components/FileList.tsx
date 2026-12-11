import type { SourceFile } from '../api.ts'
import { fileName, filePackage, fileShare, lineMarkKeys } from '../coverage.ts'
import Breakable from './Breakable.tsx'
import styles from './FileList.module.css'
import form from './form.module.css'
import OptionList from './OptionList.tsx'

// The source files of the code that the replay measures. A box and a check box narrow the list,
// and a click on a file opens its source.
export default function FileList({
  files,
  open,
  search,
  onSearch,
  onlyGaps,
  onOnlyGaps,
  onOpen,
}: {
  // The files that the search and the check box leave, in the order of the list.
  files: SourceFile[]
  // The path of the file that is open.
  open: string | null
  search: string
  onSearch: (search: string) => void
  onlyGaps: boolean
  onOnlyGaps: (onlyGaps: boolean) => void
  onOpen: (path: string) => void
}) {
  return (
    <section data-component="FileList" className={`card ${styles.card}`}>
      <label className={styles.search}>
        <span className={form.hidden}>Filter by file or package</span>
        <input
          className={`${form.field} ${styles.field}`}
          type="search"
          placeholder="Filter by file or package"
          value={search}
          onChange={(event) => onSearch(event.target.value)}
        />
      </label>
      <label className={styles.only}>
        <input type="checkbox" checked={onlyGaps} onChange={(event) => onOnlyGaps(event.target.checked)} />
        Only files with a gap
      </label>
      {files.length === 0 ? (
        <p className={styles.none}>No file matches.</p>
      ) : (
        <OptionList
          label="Source files"
          className={styles.files}
          picked={files.findIndex((file) => file.path === open)}
          onPick={(index) => onOpen(files[index].path)}
          options={files.map((file) => ({
            key: file.path,
            className: file.path === open ? `${styles.file} ${styles.open}` : styles.file,
            content: (
              <>
                <div className={styles.top}>
                  <Breakable text={fileName(file.path)} after="." className={styles.name} />
                  <span className={styles.share}>
                    {fileShare(file)}
                    <span className={form.hidden}> of its lines fully run</span>
                  </span>
                </div>
                <div className={styles.package}>
                  <Breakable text={filePackage(file.path)} after="/" />
                </div>
                {/* The bar repeats the share as a picture: covered, partly run and never run lines. */}
                <div aria-hidden className={styles.bar}>
                  {lineMarkKeys
                    .filter((key) => file[key].length > 0)
                    .map((key) => (
                      <span key={key} className={styles[key]} style={{ flexGrow: file[key].length }} />
                    ))}
                </div>
              </>
            ),
          }))}
        />
      )}
    </section>
  )
}
