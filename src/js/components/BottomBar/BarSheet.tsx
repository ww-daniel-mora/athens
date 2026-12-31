import * as React from 'react';
import { Box, Dialog, Portal, VisuallyHidden } from '@chakra-ui/react';
import { useBackCloses } from '@/hooks/useBackCloses';

export interface BarSheetProps {
  open: boolean;
  onClose(): void;
  /** The name of the sheet, for those who hear it. */
  label: string;
  children: React.ReactNode;
}

/** How far a finger pulls the sheet down before it closes. */
const PULL = 48;

/**
 * A sheet that opens from the bar at the bottom of a narrow screen and rests on it. The bar stays in use: pressing its
 * button again closes the sheet. So do a pull down, a press on the page, back, and whatever in the sheet has
 * `data-closes`.
 */
export const BarSheet = ({ open, onClose, label, children }: BarSheetProps) => {
  const from = React.useRef<number | null>(null);
  const [pulled, setPulled] = React.useState(0);
  useBackCloses(open, onClose);
  React.useEffect(() => { if (open) setPulled(0); }, [open]);
  return (
    <Dialog.Root
      open={open}
      // The bar, and what a row opens elsewhere in the document, stay in reach.
      modal={false}
      closeOnInteractOutside={false}
      onOpenChange={details => { if (!details.open) onClose(); }}
      lazyMount
      unmountOnExit
    >
      <Portal>
        {open && (
          <Box
            data-testid="sheet-backdrop"
            aria-hidden
            position="fixed"
            inset={0}
            bottom="var(--bar-with-words)"
            zIndex="modal"
            bg="blackAlpha.500"
            animation="fade-in 150ms ease-out"
            onClick={onClose}
          />
        )}
        <Dialog.Positioner
          position="fixed"
          inset="auto 0 var(--bar-with-words) 0"
          width="auto"
          height="auto"
          padding={0}
          overflow="visible"
          alignItems="flex-end"
        >
          <Dialog.Content
            className="chakra-theme menu-letters menu-surface bar-sheet"
            margin={0}
            maxWidth="40rem"
            width="100%"
            maxHeight="min(46rem, calc(var(--screen-height) - var(--bar-with-words) - var(--safe-area-inset-top) - 2.5rem))"
            display="flex"
            flexDirection="column"
            overflow="hidden"
            // A dialog has the color of a card by itself.
            background="var(--athens-menu-image), var(--athens-menu)"
            borderRadius="lg"
            borderBottomRadius={0}
            paddingLeft="var(--safe-area-inset-left)"
            paddingRight="var(--safe-area-inset-right)"
            style={{ transform: pulled ? `translateY(${pulled}px)` : undefined }}
            onClick={event => (event.target as Element).closest('[data-closes]') && onClose()}
          >
            <Box
              aria-hidden
              flexShrink={0}
              paddingBlock={2.5}
              touchAction="none"
              onPointerDown={event => {
                from.current = event.clientY;
                event.currentTarget.setPointerCapture(event.pointerId);
              }}
              onPointerMove={event => from.current !== null && setPulled(Math.max(0, event.clientY - from.current))}
              onPointerUp={() => {
                from.current = null;
                if (pulled > PULL) onClose();
                setPulled(0);
              }}
              onPointerCancel={() => { from.current = null; setPulled(0); }}
            >
              <Box width="2rem" height="4px" marginInline="auto" borderRadius="full" bg="foreground.tertiary" />
            </Box>
            <VisuallyHidden><Dialog.Title>{label}</Dialog.Title></VisuallyHidden>
            {children}
          </Dialog.Content>
        </Dialog.Positioner>
      </Portal>
    </Dialog.Root>
  );
};
