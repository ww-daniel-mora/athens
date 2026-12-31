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

const PhotosContext = React.createContext<ReadonlyMap<string, string>>(new Map());

/** Gives every avatar inside it the photo of its person. `photos` has their addresses by name. */
export const PhotosProvider = ({ photos, children }: {
  photos: ReadonlyMap<string, string>;
  children?: React.ReactNode;
}) => <PhotosContext.Provider value={photos}>{children}</PhotosContext.Provider>;

/** Shows the photo of the person, or the initials when there is none or it does not load.
 * `bg` tells who is who on a page, so with a photo it is a ring around it. */
export const SimpleAvatar = React.forwardRef<HTMLDivElement, SimpleAvatarProps>(
  ({ name, bg, color, ...rest }, ref) => {
    const photo = React.useContext(PhotosContext).get(name ?? '');
    const ring = photo && bg ? { outline: '2px solid', outlineColor: bg } : {};

    return (
      <Avatar.Root ref={ref} {...makeAvatarColor(bg, color)} {...ring} {...rest}>
        <Avatar.Fallback name={name} />
        {photo && <Avatar.Image src={photo} alt={name} draggable={false} />}
      </Avatar.Root>
    );
  }
);
