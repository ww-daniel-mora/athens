import * as React from 'react';
import { Portal, Tooltip } from '@chakra-ui/react';

export interface SimpleTooltipProps {
  label: React.ReactNode;
  isOpen?: boolean;
  hasArrow?: boolean;
  placement?: string;
  children: React.ReactElement;
  /**
   * Set this when `children`'s trigger element is ALREADY owned by a
   * different compound component's own Trigger (e.g. nested inside a
   * Menu.Trigger asChild - see PresenceDetails.tsx's ConnectionButton).
   * Wrapping the same element in a second Tooltip.Trigger asChild there
   * clobbers the other component's own data-scope/data-part tracking
   * attributes, so Ark's tooltip machine never finds a real anchor
   * element and Floating UI's positioning math never runs at all
   * (confirmed directly: the --x/--y CSS custom properties it's supposed
   * to compute are simply absent, and the tooltip renders at the
   * positioner's static 0,0 fallback instead).
   *
   * Passing the id of that already-existing trigger element here uses
   * Zag.js's own composition escape hatch (Tooltip.Root's `ids.trigger`
   * option, "useful for composition" per its own docstring) for
   * POSITIONING only - Floating UI looks the element up by id to compute
   * where the tooltip should render. It does NOT attach hover listeners
   * to that element (only Tooltip.Trigger's own asChild render does
   * that, which is exactly what triggerId mode skips to avoid the
   * conflict above) - confirmed directly: without also controlling
   * `isOpen`, the tooltip is correctly positioned but never opens at
   * all. So triggerId mode REQUIRES the caller to also drive `isOpen`
   * explicitly (e.g. via its own onMouseEnter/onMouseLeave on the real
   * trigger element) - see ConnectionButton for the reference
   * implementation of this pairing.
   */
  triggerId?: string;
}

// What a finger taps to act on. On anything else a tap is free to open the
// tooltip.
const CONTROLS = 'button, a[href], input, select, textarea, [role="button"], [role="menuitem"], [role="slider"]';

// A finger cannot hover. Holding it on the trigger opens the tooltip, as on
// Android, and so does a tap on a trigger that does nothing else. The next
// touch or a scroll closes it.
const useOpenByTouch = () => {
  const [open, setOpen] = React.useState(false);
  const pointer = React.useRef('mouse');
  const held = React.useRef(false);

  React.useEffect(() => {
    if (!open) return;
    const close = () => setOpen(false);
    document.addEventListener('pointerdown', close, true);
    document.addEventListener('scroll', close, true);
    return () => {
      document.removeEventListener('pointerdown', close, true);
      document.removeEventListener('scroll', close, true);
    };
  }, [open]);

  const triggerProps = {
    onPointerDown: (event: React.PointerEvent) => {
      pointer.current = event.pointerType;
      held.current = false;
    },
    onContextMenu: (event: React.MouseEvent) => {
      if (pointer.current === 'mouse') return;
      event.preventDefault();
      event.stopPropagation();
      held.current = true;
      setOpen(true);
    },
    onClickCapture: (event: React.MouseEvent) => {
      if (pointer.current === 'mouse') return;
      // From what was tapped, so that a control inside the trigger still acts.
      const informsOnly = !(event.target as Element).closest(CONTROLS);
      // Letting go after holding must not also act.
      if (!held.current && !informsOnly) return;
      event.preventDefault();
      event.stopPropagation();
      if (informsOnly) setOpen(true);
      held.current = false;
    },
  };

  return [open, triggerProps] as const;
};

// v3's Tooltip is a compound API (Root/Trigger/Positioner/Content) built on Ark's tooltip
// machine, replacing v2's single-component `label` prop. This wrapper keeps the old
// `<Tooltip label={...}>{child}</Tooltip>` call shape every real usage in this codebase already
// has, so call sites don't need their own compound-API rewrite.
export const SimpleTooltip = React.forwardRef<HTMLElement, SimpleTooltipProps>(
  ({ label, isOpen, hasArrow, placement, children, triggerId, ...rest }, ref) => {
    const [openByPointer, setOpenByPointer] = React.useState(false);
    const [openByTouch, touchProps] = useOpenByTouch();

    return (
      <Tooltip.Root
        open={isOpen ?? (openByTouch || openByPointer)}
        onOpenChange={({ open }) => setOpenByPointer(open)}
        positioning={placement ? { placement } : undefined}
        ids={triggerId ? { trigger: triggerId } : undefined}
        {...rest}
      >
        {triggerId ? (
          children
        ) : (
          <Tooltip.Trigger asChild ref={ref} {...touchProps}>
            {children}
          </Tooltip.Trigger>
        )}
        {/* Portaled to document.body, matching Menu/Popover elsewhere in this codebase
            (e.g. PresenceDetails.tsx's Menu.Positioner) - without it, Floating UI computes
            this Positioner's coordinates for the viewport but the browser then applies them
            relative to whatever positioned ancestor the trigger happens to be nested inside,
            so the gutter offset can silently collapse and the tooltip content render on top
            of its own trigger. pointerEvents="none" is defense in depth on top of that: a
            non-interactive tooltip bubble should never be able to block hover hit-testing on
            the trigger underneath it, even in some future edge case that reintroduces a small
            overlap - without it, the tooltip covering its own trigger makes the browser think
            the pointer left the trigger, closing the tooltip, which un-covers the trigger and
            reopens it - an endless rapid open/close loop while genuinely still hovering
            (confirmed directly: this exact loop was reproduced and measured before this fix). */}
        <Portal>
          <Tooltip.Positioner pointerEvents="none">
            <Tooltip.Content>
              {hasArrow && <Tooltip.Arrow />}
              {label}
            </Tooltip.Content>
          </Tooltip.Positioner>
        </Portal>
      </Tooltip.Root>
    );
  }
);
