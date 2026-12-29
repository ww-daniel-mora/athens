import React from 'react'
import 'emoji-picker-element';
import {
  Box,
  Button,
  PopoverRoot,
  PopoverTrigger,
  PopoverPositioner,
  Portal,
  PopoverBody,
  PopoverContent,
  useDisclosure,
} from "@chakra-ui/react";
import { PlusIcon } from '@/Icons/Icons'
import { useBackCloses } from '@/hooks/useBackCloses';
import { sheetPopoverContent, sheetPopoverPositioner } from '@/utils/bottomSheet';
import { semanticTokensV2Shape } from '../theme/rawSemanticTokens';

// Workaround for https://github.com/nolanlawson/emoji-picker-element/issues/220
// Without this, the console gets spammed with uncaught errors when editing blocks.
// I can reproduce it by creating several blocks, then clicking on the dev console, then
// clicking on a block.
// This is a bad workaround because it might cause it to ignore other IDB errors, but
// we don't use IDB anywhere else for now.
window.addEventListener("unhandledrejection", event => {
  if (event.reason.message == "Failed to execute 'transaction' on 'IDBDatabase': The database connection is closing.") {
    event.preventDefault();
  }
});


interface EmojiPickerProps {
  onEmojiSelected: (event) => void;
}

// The picker is a web component. It takes custom properties, and no tokens of Chakra.
const { colors } = semanticTokensV2Shape;

export const EmojiPicker = ({ onEmojiSelected }: EmojiPickerProps) => {
  const ref = React.useRef(null)
  React.useEffect(() => {
    ref.current.addEventListener('emoji-click', event => {
      onEmojiSelected(event)
    })
    ref.current.skinToneEmoji = '👍'
  }, [])

  return <Box
    borderRadius="md"
    overflow="hidden"
    width="max-content"
    css={{
      // Below md the picker is a sheet as wide as the screen.
      mdDown: { width: "100%", "& emoji-picker": { width: "100%" } },
      "& emoji-picker": {
        "--background": colors["background.attic"].default, // Background of the entire <emoji-picker>

        "--border-color": colors["separator.divider"].default,
        "--border-size": "1px", // Width of border used in most of the picker

        "--button-active-background": colors["interaction.surface.active"].default, // Background of an active button
        "--button-hover-background": colors["interaction.surface.hover"].default, // Background of a hovered button

        "--category-emoji-padding": "var(--emoji-padding)", // Vertical / horizontal padding on category emoji, if you want it to be different from--emoji - padding
        "--category-emoji-size": "var(--emoji-size)", // Width / height of category emoji, if you want it to be different from--emoji - size
        "--category-font-color": colors["foreground.secondary"].default,	// Font color of custom emoji category headings
        "--category-font-size": "1rem", // Font size of custom emoji category headings

        "--emoji-padding": "0.5rem", // Vertical and horizontal padding on emoji
        "--emoji-size": "1.375rem", // Width and height of all emoji

        "--indicator-color": colors["link"].default,	// Color of the nav indicator
        "--indicator-height": "3px", // Height of the nav indicator

        "--input-border-color": colors["separator.divider"].default,
        "--input-border-radius": "0.5rem",
        "--input-border-size": "1px",
        "--input-font-color": colors["foreground.primary"].default,
        "--input-font-size": "1rem",
        "--input-line-height": "1.5",
        "--input-padding": "0.25rem",
        "--input-placeholder-color": colors["foreground.secondary"].default,

        "--num-columns": "8", // How many columns to display in the emoji grid

        "--outline-color": "var(--athens-focus)",	// Focus outline color
        "--outline-size": "2px", // Focus outline width

        "--skintone-border-radius": "1rem" // Border radius of the skintone dropdown
      }
    }}
  >{React.createElement('emoji-picker', { ref })}</Box>;
}

interface EmojiPickerPopoverProps extends EmojiPickerProps {
  buttonLabel?: React.ReactElement;
}

export const EmojiPickerPopoverContent = ({ onEmojiSelected, onClose }) => {
  return <Portal>
    <PopoverPositioner css={sheetPopoverPositioner}>
      <PopoverContent minWidth="max-content" css={sheetPopoverContent}>
        <PopoverBody p={0} >
          <EmojiPicker onEmojiSelected={(event) => {
            onEmojiSelected(event);
            onClose && onClose();
          }} />
        </PopoverBody>
      </PopoverContent>
    </PopoverPositioner>
  </Portal>
}

export const EmojiPickerPopover = ({ onEmojiSelected, buttonLabel = <PlusIcon /> }: EmojiPickerPopoverProps) => {
  const { open, onToggle, onClose } = useDisclosure()
  useBackCloses(open, onClose);

  return <PopoverRoot
    restoreFocus={false}
    closeOnInteractOutside={false}
    open={open}
    onOpenChange={(details) => { if (!details.open) onClose(); }}
  >
    <PopoverTrigger asChild>
      <Button onClick={onToggle}>{buttonLabel}</Button>
    </PopoverTrigger>
    <EmojiPickerPopoverContent onEmojiSelected={onEmojiSelected} onClose={onClose} />
  </PopoverRoot>
}
