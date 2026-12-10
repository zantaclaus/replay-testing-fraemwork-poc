import { afterEach, describe, expect, it, vi } from 'vitest'
import { copyText } from './clipboard.ts'

// jsdom has neither a clipboard nor the older copy command. Each spec gives the page what its browser has.
function giveClipboard(writeText: (text: string) => Promise<void>) {
  vi.stubGlobal('navigator', { clipboard: { writeText } })
}

function giveCopyCommand(command: (name: string) => boolean) {
  Object.defineProperty(document, 'execCommand', { value: command, configurable: true })
}

afterEach(() => {
  Reflect.deleteProperty(document, 'execCommand')
  document.body.replaceChildren()
})

describe('copyText', () => {
  it('puts the text on the clipboard of the browser', async () => {
    const writeText = vi.fn(async () => {})
    giveClipboard(writeText)

    expect(await copyText('http://app.test/replays/1')).toBe(true)
    expect(writeText).toHaveBeenCalledWith('http://app.test/replays/1')
  })

  it('copies the older way on a page that has no clipboard, and leaves nothing behind', async () => {
    vi.stubGlobal('navigator', {})
    let selected = ''
    const command = vi.fn(() => {
      const field = document.activeElement
      selected = field instanceof HTMLTextAreaElement ? field.value.slice(field.selectionStart, field.selectionEnd) : ''
      return true
    })
    giveCopyCommand(command)
    const button = document.createElement('button')
    document.body.appendChild(button)
    button.focus()

    expect(await copyText('http://app.test/replays/1')).toBe(true)
    expect(command).toHaveBeenCalledWith('copy')
    expect(selected).toBe('http://app.test/replays/1')
    expect(document.querySelector('textarea')).toBeNull()
    expect(document.activeElement).toBe(button)
  })

  it('copies the older way when the browser refuses the clipboard', async () => {
    giveClipboard(async () => {
      throw new Error('the page may not write to the clipboard')
    })
    const command = vi.fn(() => true)
    giveCopyCommand(command)

    expect(await copyText('text')).toBe(true)
    expect(command).toHaveBeenCalledWith('copy')
  })

  it('says that nothing was copied when the browser can do neither', async () => {
    vi.stubGlobal('navigator', {})

    expect(await copyText('text')).toBe(false)
    expect(document.querySelector('textarea')).toBeNull()
  })

  it('says that nothing was copied when the older way refuses too', async () => {
    vi.stubGlobal('navigator', {})
    giveCopyCommand(() => false)

    expect(await copyText('text')).toBe(false)
  })
})
