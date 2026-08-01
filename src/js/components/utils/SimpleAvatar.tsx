import * as React from 'react';
import { Avatar } from '@chakra-ui/react';
import { readableColor } from 'polished';

export interface SimpleAvatarProps {
  name?: string;
  bg?: string;
  color?: string;
  [key: string]: any;
}

// v2's theme.js had a dynamic Avatar baseStyle that auto-picked a readable contrast color
// whenever only one of bg/color was passed (e.g. presence/views.cljs passes only bg) - v3's
// recipe system has no theme-aware style functions, so that logic moves here instead.
const makeAvatarColor = (bg?: string, color?: string) => {
  if (bg && color) {
    return { bg, color };
  } else if (bg && !color) {
    return { bg, color: readableColor(bg) };
  } else if (color && !bg) {
    return { bg: readableColor(color), color };
  }
  return {};
};

// v3's Avatar is a compound API (Root/Fallback/Image/Icon) - v2's single-tag `<Avatar name={...}
// bg={...} />` (always used name-derived-initials-only in this codebase, no image src anywhere)
// has no direct v3 equivalent, so this wrapper keeps that call shape. Every real usage only ever
// passes name/bg/size/color-ish style props, all of which are just forwarded onto Avatar.Root.
export const SimpleAvatar = React.forwardRef<HTMLDivElement, SimpleAvatarProps>(
  ({ name, bg, color, ...rest }, ref) => {
    return (
      <Avatar.Root ref={ref} {...makeAvatarColor(bg, color)} {...rest}>
        <Avatar.Fallback name={name} />
      </Avatar.Root>
    );
  }
);
