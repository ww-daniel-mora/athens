import * as React from 'react';
import { Avatar } from '@chakra-ui/react';

export interface SimpleAvatarProps {
  name?: string;
  [key: string]: any;
}

// v3's Avatar is a compound API (Root/Fallback/Image/Icon) - v2's single-tag `<Avatar name={...}
// bg={...} />` (always used name-derived-initials-only in this codebase, no image src anywhere)
// has no direct v3 equivalent, so this wrapper keeps that call shape. Every real usage only ever
// passes name/bg/size/color-ish style props, all of which are just forwarded onto Avatar.Root.
export const SimpleAvatar = React.forwardRef<HTMLDivElement, SimpleAvatarProps>(
  ({ name, ...rest }, ref) => {
    return (
      <Avatar.Root ref={ref} {...rest}>
        <Avatar.Fallback name={name} />
      </Avatar.Root>
    );
  }
);
