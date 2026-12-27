import React, { ReactNode } from 'react';
import { mergeRefs, ButtonProps } from '@chakra-ui/react';
import { RowButton } from '@/Row/Row';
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

  return <RowButton
    className={['anchor', isClosedWithChildren && 'closed-with-children'].filter(Boolean).join(' ')}
    ref={refs}
    aria-label="Block anchor"
    css={{
      gridArea: "anchor",
      "& svg": {
        transform: "scale(1.0001)", // Prevents the bullet being squished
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
  </RowButton>
});
