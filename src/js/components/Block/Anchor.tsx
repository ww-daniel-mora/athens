import React, { ReactNode } from 'react';
import { IconButton, mergeRefs, ButtonProps } from '@chakra-ui/react';
import { ColonIcon, BulletIcon, DashIcon } from '@/Icons/Icons';

const ANCHORS = {
  "bullet": <BulletIcon />,
  "colon": <ColonIcon />,
  "dash": <DashIcon />
}


type Anchors = typeof ANCHORS;
type AnchorImage = keyof Anchors;

export interface AnchorProps extends ButtonProps {
  anchorElement?: AnchorImage | number;
  isClosedWithChildren: boolean;
  block: any;
  uidSanitizedBlock: any;
  shouldShowDebugDetails: boolean;
  as: ReactNode;
}


/**
 * A handle and indicator of a block's position in the document
*/
export const Anchor = React.forwardRef((props: AnchorProps, ref) => {

  const { isClosedWithChildren,
    anchorElement = "bullet",
    shouldShowDebugDetails,
    uidSanitizedBlock,
    ...buttonProps
  } = props;
  const innerRef = React.useRef(null);
  const refs = mergeRefs(innerRef, ref);

  return <IconButton
    className={['anchor', isClosedWithChildren && 'closed-with-children'].filter(Boolean).join(' ')}
    ref={refs}
    aria-label="Block anchor"
    colorPalette="subtle"
    variant="ghost"
    size="sm"
    css={{
      gridArea: "anchor",
      flexShrink: 0,
      position: 'relative',
      appearance: "none",
      placeItems: "center",
      placeContent: "center",
      display: "flex",
      alignItems: "flex-start",
      alignSelf: "flex-start",
      minHeight: "inherit",
      zIndex: 2,
      minWidth: "0",
      h: "var(--control-height)",
      w: "auto",
      fontSize: "inherit",
      p: 0,
      // Under a finger the row is 44px (see Container), and the glyph sits
      // level with the first line of text.
      "@media (pointer: coarse)": {
        minWidth: "44px",
        alignItems: "center",
      },
      // Every nested key here needs a literal `&` somewhere to be
      // recognized as a selector at all (Chakra v3's css prop treats a
      // bare key like "svg" or "svg path" as an invalid style property,
      // not a selector - see AllPagesTable.tsx's columnWidthCss for the
      // full mechanism). The three-level nesting this had
      // (&.closed-with-children > "svg path" > {transform, stroke, fill})
      // was especially broken: without `&` on the inner "svg path" key,
      // it generated three garbage empty rules
      // (".css-xxx transform.closed-with-children { }" etc, confirmed via
      // document.styleSheets) instead of the intended hollow-ring style
      // for a collapsed bullet with children - every bullet in Athens
      // silently lost that distinction.
      "& svg": {
        pointerEvents: "none",
        transform: "scale(1.0001)", // Prevents the bullet being squished
        overflow: "visible", // Prevents the bullet being cropped
        width: "1em",
        height: "1em",
        "& *": {
          vectorEffect: "non-scaling-stroke"
        }
      },
      "& svg path": {
        transformOrigin: 'center',
        transition: 'transform 0.15s ease-out, stroke 0.15s ease-out, fill 0.15s ease-out',
        stroke: "transparent",
        strokeWidth: "0.125em",
        fill: "currentColor",
      },
      "&.closed-with-children svg path": {
        transform: "scale(1.25)",
        stroke: 'currentColor',
        fill: "none",
      }
    }}
    {...buttonProps}
  >
    {ANCHORS[anchorElement] ? ANCHORS[anchorElement] : anchorElement}
  </IconButton>
});
