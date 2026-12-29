/** How long the hidden frame is kept, so the print dialog can still read it. */
const KEEP_MS = 60_000

/** Opens the browser's print dialog for a PDF. */
export function printBlob(blob: Blob): void {
  const url = URL.createObjectURL(blob)
  const frame = document.createElement('iframe')
  frame.style.display = 'none'
  frame.onload = () => frame.contentWindow?.print()
  frame.src = url
  document.body.append(frame)
  setTimeout(() => {
    frame.remove()
    URL.revokeObjectURL(url)
  }, KEEP_MS)
}
