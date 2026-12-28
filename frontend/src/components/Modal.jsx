import { useEffect, useId, useRef } from 'react'

// Native dialog traps focus and supports Escape. Parent controls visibility.
export default function Modal({ open, title, onClose, children, actions }) {
  const dialog = useRef(null)
  const titleId = useId()
  useEffect(() => {
    const element = dialog.current
    if (open && !element.open) element.showModal()
    if (!open && element.open) element.close()
    return () => { if (element.open) element.close() }
  }, [open])

  return (
    <dialog ref={dialog} className="modal" aria-labelledby={titleId}
      onCancel={event => { event.preventDefault(); onClose() }}>
      <div className="section-title">
        <h2 id={titleId}>{title}</h2>
        <button type="button" className="quiet" onClick={onClose} aria-label="Close dialog">×</button>
      </div>
      {children}
      {actions && <div className="modal-actions">{actions}</div>}
    </dialog>
  )
}
