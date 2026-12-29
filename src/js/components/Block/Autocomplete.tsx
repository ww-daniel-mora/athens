
import React from 'react';
import {
  Box,
  PopoverRoot,
  Button,
  PopoverTrigger,
  PopoverPositioner,
  PopoverContent,
  Portal,
  ButtonProps
} from '@chakra-ui/react';
import getCaretCoordinates from 'textarea-caret';
import { usePointerCoarse } from '../hooks/usePointerCoarse';
import { bottomBarHeight, keyboardInset, scrollBehavior } from '../hooks/useVisualViewport';

// v3 removed useOutsideClick - closest equivalent is a manually-attached document listener,
// checking the ref the same way the old hook did internally.
const useOutsideClick = ({ ref, handler }) => {
  React.useEffect(() => {
    const listener = (event) => {
      if (!ref.current || ref.current.contains(event.target)) return;
      handler();
    };
    document.addEventListener('mousedown', listener);
    return () => document.removeEventListener('mousedown', listener);
  }, [ref, handler]);
}

const getCaretPositionFromKeyDownEvent = (event) => {
  if (event?.target) {
    const target = event.target;
    const selectionStart = target.selectionStart;
    const { left: caretLeft, top: caretTop, height: caretHeight } = getCaretCoordinates(event.target, selectionStart);
    const { x: targetLeft, y: targetTop } = event?.target.getBoundingClientRect();
    // `caretTop` is where the glyph starts, part way down its line. The menu
    // goes under or over the whole line.
    const style = getComputedStyle(target);
    const intoLine = (caretTop - target.clientTop - parseFloat(style.paddingTop))
      % (parseFloat(style.lineHeight) || caretHeight);
    const position = {
      left: caretLeft + targetLeft,
      top: caretTop - intoLine + targetTop,
      height: caretHeight + targetTop,
    }
    return position;
  }
}

const scrollToEl = (el, nearest) => {
  if (el) {
    el.scrollIntoView(nearest
      // Centering would also pan the page under an on-screen keyboard.
      ? { behavior: scrollBehavior(), block: 'nearest', inline: 'nearest' }
      : { behavior: 'smooth', block: 'center', inline: 'center' });
  }
}

// Room the menu wants under the caret before it opens above instead.
const ROOM_BELOW = 200;
// floating-ui's own distance from the edges of the viewport.
const EDGE = 8;

// Where the menu goes when there may be an on-screen keyboard: inside the
// visual viewport, under the caret's line or, failing room there, over it.
const placeInVisualViewport = (position, anchorHeight) => {
  const viewport = window.visualViewport;
  const top = viewport.offsetTop;
  const bottom = top + viewport.height - bottomBarHeight();
  // A caret scrolled out of sight leaves the menu at the nearest edge.
  const anchorTop = Math.max(top, Math.min(position.top, bottom - anchorHeight));
  const below = bottom - anchorTop - anchorHeight - EDGE;
  const above = anchorTop - top - EDGE;
  const flip = below < ROOM_BELOW && above > below;
  return {
    left: position.left,
    top: anchorTop,
    placement: flip ? 'top-start' as const : 'bottom-start' as const,
    maxHeight: Math.max(flip ? above : below, 0),
  };
}

export const AutocompleteButton = (props: ButtonProps) => {
  const { children, isActive, ...buttonProps } = props;
  const buttonRef = React.useRef(null);
  const isCoarse = usePointerCoarse();

  React.useEffect(() => {
    if (isActive && buttonRef.current) {
      scrollToEl(buttonRef.current, isCoarse || keyboardInset() > 0);
    }
  }, [isActive]);

  return (
    <Button
      ref={buttonRef}
      variant="ghost"
      size="sm"
      borderRadius={0}
      flexShrink={0}
      maxWidth="100%"
      justifySelf="stretch"
      overflowX="hidden"
      display="inline-block"
      textAlign="left"
      justifyContent="flex-start"
      data-active={isActive || undefined}
      // Keep focus in the editor: a blur queues a save of the text still
      // holding the trigger, which can undo what the item writes.
      onMouseDown={(e) => e.preventDefault()}
      textOverflow="ellipsis"
      whiteSpace="nowrap"
      fontWeight="normal"
      _first={{
        borderTopRadius: "inherit",
      }}
      _last={{
        borderBottomRadius: "inherit",
      }}
      {...buttonProps}
    >
      {children}
    </Button>
  );
}

export const Autocomplete = ({ isOpen, onClose, event, children }) => {
  const menuRef = React.useRef(null);
  const anchorRef = React.useRef(null);
  const [menuPosition, setMenuPosition] = React.useState({ left: null, top: null });
  const [placed, setPlaced] = React.useState(null);
  const isCoarse = usePointerCoarse();

  useOutsideClick({
    ref: menuRef,
    handler: () => onClose(),
  })

  React.useEffect(() => {
    const target = event?.target;
    if (isOpen && target) {
      const position = getCaretPositionFromKeyDownEvent(event);
      if (position.left && position.top) {
        setMenuPosition(position);
      } else {
        onClose();
      }
    }
  }, [isOpen]);

  // With a keyboard up, or on a touch device where the browser may have shrunk
  // the page for one, the room around the caret changes while the menu is open.
  // Otherwise (a desktop) `placed` stays null and nothing here applies.
  React.useLayoutEffect(() => {
    const target = event?.target;
    if (!isOpen || !target || !window.visualViewport) return;

    let frame = null;
    const place = () => {
      frame = null;
      if (!target.isConnected || !(isCoarse || keyboardInset() > 0)) {
        setPlaced(null);
        return;
      }
      const next = placeInVisualViewport(
        getCaretPositionFromKeyDownEvent(event), anchorRef.current?.offsetHeight || 24);
      setPlaced(prev => prev && Object.keys(next).every(key => prev[key] === next[key]) ? prev : next);
    };
    // A frame later, so that --keyboard-inset and the layout are up to date.
    const schedule = () => { frame ??= requestAnimationFrame(place); };

    place();
    window.visualViewport.addEventListener('resize', schedule);
    window.visualViewport.addEventListener('scroll', schedule);
    window.addEventListener('resize', schedule);
    // Capturing: the page scrolls inside its own containers.
    document.addEventListener('scroll', schedule, true);
    return () => {
      cancelAnimationFrame(frame);
      window.visualViewport.removeEventListener('resize', schedule);
      window.visualViewport.removeEventListener('scroll', schedule);
      window.removeEventListener('resize', schedule);
      document.removeEventListener('scroll', schedule, true);
      setPlaced(null);
    };
  }, [isOpen, isCoarse, event?.target]);

  if (!isOpen) {
    return false;
  }

  const placement = placed?.placement ?? "bottom-start";
  const anchor = placed ?? menuPosition;

  return (
    <PopoverRoot
      // The positioner reads `placement` when the menu opens only.
      key={placement}
      open={isOpen}
      positioning={{ placement, offset: { mainAxis: 0, crossAxis: 0 } }}
      size="sm"
      restoreFocus={false}
      closeOnInteractOutside={false}
      autoFocus={false}
    >
      <PopoverTrigger asChild>
        <Box
          bg="red"
          visibility="hidden"
          position="fixed"
          width="px"
          height="1.5em"
          zIndex="100"
          left={anchor.left + 'px'}
          top={anchor.top + "px"}
          ref={anchorRef}
        >
        </Box>
      </PopoverTrigger>
      <Portal>
        <PopoverPositioner>
          <PopoverContent
            // athens.listeners/unfocus (a raw document mousedown listener,
            // independent of React) only spares a click from clearing
            // :editing/uid when it lands inside a known allowlist of
            // selectors - this menu is Portal-rendered, so without its own
            // entry in that allowlist a mouse click here reads as "outside
            // the block" and force-blurs whatever was just focused
            // (confirmed live: selecting "Task" from the /task menu via
            // mouse click left focus on <body> instead of the new task's
            // title). Give the popover a stable class so listeners.cljs can
            // recognize it, the same way .app-context-menu already is.
            className="autocomplete-popover"
            shadow="menu"
            bg="background.vibrancy"
            borderColor="separator.divider"
            backdropFilter="blur(20px)"
            // As wide as its longest item, where the screen has room.
            width="max-content"
            minWidth="10rem"
            maxWidth="min(24rem, calc(100vw - 1rem))"
            ref={menuRef}
            p={0}
            overflow="auto"
            maxHeight={placed
              ? `${placed.maxHeight}px`
              : `calc(var(--app-height) - 2rem - 2rem - ${menuPosition?.top || 0}px)`}
          >
            {children}
          </PopoverContent>
        </PopoverPositioner>
      </Portal>
    </PopoverRoot>)
}