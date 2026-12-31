import * as React from 'react';
import { PopoverContent, PopoverPositioner, PopoverRoot, PopoverTrigger, Portal } from '@chakra-ui/react';
import { LayoutContext } from '@/Layout/useLayoutState';

export interface PartsPopoverProps {
  /** The name of what opens, for those who hear it. */
  label: string;
  /** `line` for a button in a line at the top, `bar` for one in the bar at the bottom. */
  shape: 'line' | 'bar';
  /** Draws the button. */
  trigger: (isOpen: boolean) => React.ReactElement;
  children: React.ReactNode;
}

/** Parts of the menus that open at their button. Going to a page closes them, and so does whatever in them has `data-closes`. */
export const PartsPopover = ({ label, shape, trigger, children }: PartsPopoverProps) => {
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
      positioning={shape === 'bar' ? { placement: 'top', gutter: 32 } : { placement: 'bottom-start' }}
    >
      <PopoverTrigger asChild>{trigger(open)}</PopoverTrigger>
      <Portal>
        <PopoverPositioner>
          <PopoverContent
            className="chakra-theme menu-letters menu-surface parts-menu"
            aria-label={label}
            onClick={event => (event.target as Element).closest('[data-closes]') && setOpen(false)}
            width="max-content"
            background="var(--athens-menu-image), var(--athens-menu)"
            color="var(--athens-menu-text)"
            maxWidth="min(56rem, 94vw)"
            maxHeight="calc(var(--app-height) - 5rem)"
            display="flex"
            flexDirection="column"
            overflowY="auto"
            borderRadius="lg"
            css={{ '--athens-current-end': 'var(--menu-gutter)', '--athens-current-curve': '0px', '--athens-current-corner': 'var(--athens-corner-small)' }}
          >
            {children}
          </PopoverContent>
        </PopoverPositioner>
      </Portal>
    </PopoverRoot>
  );
};
