import React from 'react'
import { RowButton } from '@/Row/Row';

interface ToggleProps extends React.HTMLAttributes<HTMLButtonElement> {
  isOpen: boolean;
  onClick: () => void;
}

/**
 * Button to toggle the visibility of a block's child blocks.
 */
export const Toggle = (props: ToggleProps) => {
  const { isOpen, ...rest } = props;

  return (
    <RowButton
      className="toggle block-toggle"
      aria-label="Block toggle"
      css={{
        gridArea: "toggle",
        // Wider than its grid column: it reaches left into the indent, or the
        // page padding, which hold nothing else.
        "@media (pointer: coarse)": { justifySelf: "end" },
        "& svg": { transform: `rotate(${isOpen ? 90 : 0}deg)` },
      }}
      {...rest}
    >
      <svg
        viewBox="0 0 24 24"
      >
        <path d="M10 6L16 11.5L10 17"
          fill="none"
          stroke="currentColor"
          strokeWidth={2}
          strokeLinecap="round"
        />
      </svg>
    </RowButton>
  )
};
