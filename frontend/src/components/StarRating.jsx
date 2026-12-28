import { useId } from 'react'

// Two radio options per star preserve the domain's 0.5–5.0 score range.
export default function StarRating({ value = 0, onChange, disabled = false, label = 'Your rating' }) {
  const id = useId()
  return (
    <fieldset className="star-rating" disabled={disabled}>
      <legend>{label}</legend>
      <div className="stars">
        {Array.from({ length: 5 }, (_, index) => {
          const full = index + 1
          const fill = Math.max(0, Math.min(1, value - index)) * 100
          return (
            <div className="star" key={full}>
              <span aria-hidden="true" style={{ '--fill': `${fill}%` }}>★</span>
              {[full - 0.5, full].map(score => (
                <label key={score} className={`star-option ${score === full ? 'right' : 'left'}`}>
                  <input type="radio" name={id} value={score} checked={value === score}
                    aria-label={`${score} out of 5 stars`} onChange={() => onChange(score)} />
                </label>
              ))}
            </div>
          )
        })}
        <output>{value ? `${value}/5` : 'Not rated'}</output>
      </div>
    </fieldset>
  )
}
