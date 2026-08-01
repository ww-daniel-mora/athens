import * as React from 'react';
import { Tooltip } from '@chakra-ui/react';

export interface SimpleTooltipProps {
  label: React.ReactNode;
  isOpen?: boolean;
  hasArrow?: boolean;
  placement?: string;
  children: React.ReactElement;
}

// v3's Tooltip is a compound API (Root/Trigger/Positioner/Content) built on Ark's tooltip
// machine, replacing v2's single-component `label` prop. This wrapper keeps the old
// `<Tooltip label={...}>{child}</Tooltip>` call shape every real usage in this codebase already
// has, so call sites don't need their own compound-API rewrite.
export const SimpleTooltip = React.forwardRef<HTMLElement, SimpleTooltipProps>(
  ({ label, isOpen, hasArrow, placement, children, ...rest }, ref) => {
    return (
      <Tooltip.Root
        open={isOpen}
        positioning={placement ? { placement } : undefined}
        {...rest}
      >
        <Tooltip.Trigger asChild ref={ref}>
          {children}
        </Tooltip.Trigger>
        <Tooltip.Positioner>
          <Tooltip.Content>
            {hasArrow && <Tooltip.Arrow />}
            {label}
          </Tooltip.Content>
        </Tooltip.Positioner>
      </Tooltip.Root>
    );
  }
);
