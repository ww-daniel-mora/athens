import * as React from 'react';
import { ChakraProvider } from '@chakra-ui/react';
import { theme } from '../../theme/theme';
import { TaskCreationField } from './TaskCreationField';

// Every story needs a ChakraProvider - useToken (which TaskCreationField
// relies on to resolve brand/interaction.surface/sm/moderate) reads from
// Chakra's system context, not global CSS custom properties (see
// TaskCreationField.tsx's own comment on why - no --chakra-colors-* exist
// on the page outside Chakra's own resolution). Uses Athens's real theme
// (src/js/theme/theme.js), not Chakra's stock defaultSystem - confirmed
// live the stock system doesn't have Athens's own "brand"/
// "interaction.surface" semantic tokens at all, so useToken resolved to
// undefined and the border silently never rendered. This import reaches
// outside src/js/components/ - fine for Ladle (plain Vite, no path
// restriction), but the real app's production babel build only compiles
// that directory, so this pattern is Ladle-story-only, never something an
// actual shipped component can rely on.
const withChakra = (children: React.ReactNode) => (
  <ChakraProvider value={theme}>{children}</ChakraProvider>
);

export const ActiveTitle = () =>
  withChakra(
    <TaskCreationField active wide>
      <span>Follow up with Sarah on Q3 roadmap</span>
    </TaskCreationField>
  );

export const InactiveTitle = () =>
  withChakra(
    <TaskCreationField wide={false}>
      <span>Follow up with Sarah on Q3 roadmap</span>
    </TaskCreationField>
  );

export const ActiveEmpty = () =>
  withChakra(
    <TaskCreationField active wide>
      <span>&nbsp;</span>
    </TaskCreationField>
  );

// The exact scenario that took a whole session to diagnose tonight: an
// ancestor with overflow:hidden clipping right at the field's own edge.
// Regenerate this any time a similar report comes in - much faster than
// booting the full app, creating a real task, and hand-walking the DOM.
export const ActiveInsideClippingAncestor = () =>
  withChakra(
    <div style={{ overflow: 'hidden', padding: 0, width: 260, background: '#eee' }}>
      <TaskCreationField active wide>
        <span>Follow up with Sarah on Q3 roadmap</span>
      </TaskCreationField>
    </div>
  );
