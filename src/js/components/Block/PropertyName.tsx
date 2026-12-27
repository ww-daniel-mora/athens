import React from 'react'
import { Button } from '@chakra-ui/react';
import { rowText } from '@/Row/Row';

interface PropertyNameProps extends React.HTMLAttributes<HTMLButtonElement> {
  name: string;
  onClick?: React.MouseEventHandler<HTMLButtonElement>;
  onDragStart?: React.DragEventHandler<HTMLButtonElement>;
  onDragEnd?: React.DragEventHandler<HTMLButtonElement>;
}

export const PropertyName = (props: PropertyNameProps) => {
  const { name, onClick, onDragStart, onDragEnd } = props;

  return (
    <Button
      className="prop-name"
      bg="transparent"
      aria-label="Property name"
      gridArea="name"
      flexShrink={0}
      position='relative'
      appearance="none"
      border="0"
      color="foreground.secondary"
      display="flex"
      alignItems="flex-start"
      alignSelf="flex-start"
      minHeight={0}
      zIndex={2}
      minWidth="0"
      fontSize="inherit"
      h="auto"
      size="sm"
      px={0}
      lineHeight="var(--row-line)"
      css={{
        ...rowText,
        "@media (pointer: coarse)": { minWidth: "var(--touch-target)" },
        "& svg": {
          pointerEvents: "none",
          transform: "scale(1.1001)", // Prevents the bullet being squished
          overflow: "visible", // Prevents the bullet being cropped
          width: "1em",
          height: "var(--row-line)",
        },
        "& svg *": {
          vectorEffect: "non-scaling-stroke"
        },
        "& circle": {
          transformOrigin: 'center',
          transition: 'transform 0.15s ease-out, stroke 0.15s ease-out, fill 0.15s ease-out',
          stroke: "transparent",
          strokeWidth: "0.125em",
          fill: "currentColor",
        },
      }}
      draggable={onDragStart ? true : undefined}
      onDragStart={onDragStart}
      onClick={onClick}
      onDragEnd={onDragEnd}
    >
      <svg viewBox="0 0 24 24">
        <circle cx="12" cy="7" r="2.5" />
        <circle cx="12" cy="17" r="2.5" />
      </svg>
      {name}
    </Button>
  )
};
