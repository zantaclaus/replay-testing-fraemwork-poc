import { Fragment } from 'react'
import { piecesAfter } from '../format.ts'

// A name that may go on in the next line after each of the given separators, like the dots of a class name
// or the slashes of a path. So a long name breaks where a reader would break it, not in the middle of a word.
export default function Breakable({ text, after, className }: { text: string; after: string; className?: string }) {
  return (
    <span className={className}>
      {piecesAfter(text, after).map((piece, index) => (
        <Fragment key={index}>
          {index > 0 && <wbr />}
          {piece}
        </Fragment>
      ))}
    </span>
  )
}
