import * as React from 'react';
import {
  Dialog,
  Tabs,
  CloseButton,
  Box,
  useBreakpointValue,
} from '@chakra-ui/react';
import { BackCloses } from '@/Layout/BackCloses';

export interface SettingsShellProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  isAdmin: boolean;
  userPanel: React.ReactNode;
  adminPanel: React.ReactNode;
}

// Desktop gets a modal (size "lg" == 42rem maxW, matching the design mockup);
// narrow viewports get the same component tree full-screen instead of a second
// implementation - Chakra's own responsive-value hook picks the size per
// breakpoint, no hand-rolled media queries needed.
export const SettingsShell = ({ open, onOpenChange, isAdmin, userPanel, adminPanel }: SettingsShellProps) => {
  const size = useBreakpointValue<'lg' | 'full'>({ base: 'full', md: 'lg' }) ?? 'lg';

  return (
    <>
    <BackCloses open={open} onClose={() => onOpenChange(false)} />
    <Dialog.Root
      open={open}
      onOpenChange={(details) => onOpenChange(details.open)}
      size={size}
      scrollBehavior="inside"
    >
      <Dialog.Backdrop />
      <Dialog.Positioner>
        {/* minWidth={0} at every flex level below - a flex/grid item's default
            min-width is its content's intrinsic width, not 0, so a single
            oversized row deep in a card can silently grow every ancestor
            flex container (Tabs.Root, this Content) past the dialog's own
            maxW instead of being clipped/wrapped where it occurs. Confirmed
            live: without this chain, Members & invitations' row content
            pushed the whole dialog wider than its own bounds. */}
        <Dialog.Content
          minWidth={0}
          overflowX="hidden"
          // Full screen reaches the edges; the centred modal does not.
          {...(size === 'full' && {
            pt: "var(--safe-area-inset-top)",
            pr: "var(--safe-area-inset-right)",
            pb: "var(--safe-area-inset-bottom)",
            pl: "var(--safe-area-inset-left)",
          })}
        >
          <Dialog.Header
            display="flex"
            alignItems="center"
            justifyContent="space-between"
            borderBottom="1px solid"
            borderColor="separator.divider"
          >
            <Dialog.Title>Settings</Dialog.Title>
            {/* Positioned from the content's edge, so its padding does not move it. */}
            <Dialog.CloseTrigger
              asChild
              {...(size === 'full' && { mt: "var(--safe-area-inset-top)", mr: "var(--safe-area-inset-right)" })}
            >
              <CloseButton />
            </Dialog.CloseTrigger>
          </Dialog.Header>
          <Tabs.Root defaultValue="user" display="flex" flexDirection="column" minHeight={0} minWidth={0} flex={1}>
            <Tabs.List px="6" flexShrink={0}>
              <Tabs.Trigger value="user">User settings</Tabs.Trigger>
              {isAdmin && (
                <Tabs.Trigger value="admin" display="flex" alignItems="center" gap="1.5">
                  <Box as="span" width="0.375rem" height="0.375rem" borderRadius="full" bg="gold" />
                  Administration
                </Tabs.Trigger>
              )}
            </Tabs.List>
            <Box overflowY="auto" overflowX="hidden" minWidth={0} px="6" pb="10">
              <Tabs.Content value="user" minWidth={0}>{userPanel}</Tabs.Content>
              {isAdmin && <Tabs.Content value="admin" minWidth={0}>{adminPanel}</Tabs.Content>}
            </Box>
          </Tabs.Root>
        </Dialog.Content>
      </Dialog.Positioner>
    </Dialog.Root>
    </>
  );
};
