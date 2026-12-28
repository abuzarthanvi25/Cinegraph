const palette = ['#553c88', '#254d80', '#85364a', '#19666a', '#245f4d', '#444a2d']

// The source datasets do not provide poster artwork. Use initials, as in the mock-ups.
export default function Poster({ title = '', year, genres = [], large = false }) {
  const seed = [...title].reduce((sum, char) => sum + char.codePointAt(0), 0)
  const initials = title.split(/[\s:]+/).filter(Boolean).slice(0, 2).map(word => word[0].toUpperCase()).join('')
  return (
    <div className={`poster${large ? ' large' : ''}`} style={{ background: palette[seed % palette.length] }}
      aria-hidden="true">
      {year != null && <small className="poster-year">{year}</small>}
      <span>{initials}</span>
      <small className="poster-genres">{genres.slice(0, 2).join(' · ')}</small>
    </div>
  )
}
