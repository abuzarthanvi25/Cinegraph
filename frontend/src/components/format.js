export function fmt(value) {
  return value == null ? '—' : Number(value).toLocaleString(undefined, { maximumFractionDigits: 2 })
}

export function message(result) {
  return result?.graphPending
    ? 'Saved in MongoDB. Graph update pending; it will retry automatically.'
    : 'Saved successfully.'
}
