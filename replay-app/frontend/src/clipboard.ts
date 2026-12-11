// Puts a text on the clipboard. The answer says whether it worked, so that a page never says "Copied" for nothing.
export async function copyText(text: string): Promise<boolean> {
  // A page that is not served over https has no navigator.clipboard, and a browser can refuse the call.
  const clipboard: Clipboard | undefined = navigator.clipboard
  if (clipboard !== undefined) {
    try {
      await clipboard.writeText(text)
      return true
    } catch {
      // The older way below is tried next.
    }
  }
  return copyFromField(text)
}

// The older way, which also works without https: select the text in a field, and ask the browser to copy it.
function copyFromField(text: string): boolean {
  const focused = document.activeElement
  const field = document.createElement('textarea')
  field.value = text
  field.readOnly = true
  field.style.position = 'fixed'
  field.style.opacity = '0'
  document.body.appendChild(field)
  // Not every browser moves the focus to a field when its text is selected, and the copy command needs it there.
  field.focus()
  field.select()
  try {
    return document.execCommand('copy')
  } catch {
    return false
  } finally {
    field.remove()
    // The field took the focus. It goes back to where it was: the button that was pressed.
    if (focused instanceof HTMLElement) focused.focus()
  }
}
