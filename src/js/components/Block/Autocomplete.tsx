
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
    const position = {
      left: caretLeft + targetLeft,
      top: caretTop + targetTop,
      height: caretHeight + targetTop,
    }
    return position;
  }
}

const scrollToEl = (el) => {
  if (el) {
    el.scrollIntoView({
      behavior: 'smooth',
      block: 'center',
      inline: 'center',
    });
  }
}

export const AutocompleteButton = (props: ButtonProps) => {
  const { children, isActive, ...buttonProps } = props;
  const buttonRef = React.useRef(null);

  React.useEffect(() => {
    if (isActive && buttonRef.current) {
      scrollToEl(buttonRef.current);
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
  const [menuPosition, setMenuPosition] = React.useState({ left: null, top: null });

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

  if (!isOpen) {
    return false;
  }

  return (
    <PopoverRoot
      open={isOpen}
      positioning={{ placement: "bottom-start", offset: { mainAxis: 0, crossAxis: 0 } }}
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
          left={menuPosition.left + 'px'}
          top={menuPosition.top + "px"}
        >
        </Box>
      </PopoverTrigger>
      <Portal>
        <PopoverPositioner>
          <PopoverContent
            shadow="menu"
            bg="background.vibrancy"
            borderColor="separator.divider"
            backdropFilter="blur(20px)"
            maxWidth="max-content"
            ref={menuRef}
            p={0}
            overflow="auto"
            maxHeight={`calc(var(--app-height) - 2rem - 2rem - ${menuPosition?.top || 0}px)`}
          >
            {children}
          </PopoverContent>
        </PopoverPositioner>
      </Portal>
    </PopoverRoot>)
}