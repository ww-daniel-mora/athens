import React from 'react'
import { Button } from '@chakra-ui/react';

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
      placeItems="center"
      placeContent="center"
      alignSelf="flex-start"
      minHeight="inherit"
      zIndex={2}
      minWidth="0"
      fontSize="inherit"
      h="auto"
      size="sm"
      p={0}
      css={{
        "@media (pointer: coarse)": {
          minWidth: "44px",
          minHeight: "44px",
        },
        // Missing `&` meant this generated no CSS at all (see
        // AllPagesTable.tsx's columnWidthCss for the mechanism and
        // Anchor.tsx for the identical bug in the block-bullet icon this
        // marker mirrors).
        "& svg": {
          pointerEvents: "none",
          transform: "scale(1.1001)", // Prevents the bullet being squished
          overflow: "visible", // Prevents the bullet being cropped
          width: "1em",
          height: "1em",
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
