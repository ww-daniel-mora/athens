import * as React from 'react';
import { Box, PopoverContent, PopoverPositioner, PopoverRoot, PopoverTrigger, Portal } from '@chakra-ui/react';
import { LayoutContext } from '@/Layout/useLayoutState';
import { PartButton, PartButtonProps } from './PartButton';

export interface PartsMenuProps extends PartButtonProps {
  children: React.ReactNode;
}

/** A button that opens parts of the menus. Going to a page closes them, and so does choosing from a menu in them. */
export const PartsMenu = ({ children, ...button }: PartsMenuProps) => {
  const [open, setOpen] = React.useState(false);
  const { currentRouteKey } = React.useContext(LayoutContext);
  React.useEffect(() => setOpen(false), [currentRouteKey]);
  return (
    <PopoverRoot
      open={open}
      onOpenChange={details => setOpen(details.open)}
      lazyMount
      unmountOnExit
      // Clear of the microphone, which stands out of the bar.
      positioning={button.shape === 'bar' ? { placement: 'top', gutter: 32 } : { placement: 'bottom-start' }}
    >
      <PopoverTrigger asChild><PartButton {...button} /></PopoverTrigger>
      <Portal>
        <PopoverPositioner>
          <PopoverContent
            className="chakra-theme menu-letters menu-surface parts-menu"
            aria-label={button.word}
            // Also from a menu of a part, which is elsewhere in the document but not in React.
            onClick={event => (event.target as Element).closest('[role="menuitem"]') && setOpen(false)}
            width="max-content"
            background="var(--athens-menu-image), var(--athens-menu)"
            color="var(--athens-menu-text)"
            maxWidth="min(56rem, 94vw)"
            maxHeight="calc(var(--app-height) - 5rem)"
            overflowY="auto"
            borderRadius="lg"
            css={{ '--athens-current-end': 'var(--menu-gutter)', '--athens-current-curve': '0px', '--athens-current-corner': 'var(--athens-corner-small)' }}
          >
            <Box
              display="grid"
              gridAutoFlow="column"
              gridAutoColumns="minmax(0, 17rem)"
              alignItems="start"
              gap={2}
              paddingBlock={3}
              paddingInline={1}
            >
              {children}
            </Box>
          </PopoverContent>
        </PopoverPositioner>
      </Portal>
    </PopoverRoot>
  );
};
