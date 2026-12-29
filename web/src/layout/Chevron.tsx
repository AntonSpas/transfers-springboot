interface ChevronProps {
  direction?: 'right' | 'down' | 'left';
}

/** Шеврон «›» или «⌄» из макетов; значок декоративный, поэтому скрыт от экранных читалок. */
export function Chevron({ direction = 'right' }: ChevronProps) {
  const pointsByDirection = {
    right: '9 6 15 12 9 18',
    down: '6 9 12 15 18 9',
    left: '15 6 9 12 15 18',
  };
  const points = pointsByDirection[direction];
  return (
    <svg
      width="20"
      height="20"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
    >
      <polyline points={points} />
    </svg>
  );
}
