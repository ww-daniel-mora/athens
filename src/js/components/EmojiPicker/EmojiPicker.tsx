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
import { BackCloses } from '@/Layout/BackCloses';
import { rawSemanticColors, rawSemanticShadows } from '../theme/rawSemanticTokens';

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

const colorForMode = (mode, token) => mode === 'light' ? token.default : token._dark;

export const EmojiPicker = ({ onEmojiSelected }: EmojiPickerProps) => {
  const ref = React.useRef(null)
  // v3 has no useColorMode()/useTheme() (see AppToolbar.tsx and theme.js for the same removal) -
  // colors/shadows read straight from the raw {default, _dark} theme data (unaffected by the
  // v3 token-shape rewrite, see theme.js's rawSemanticColors/rawSemanticShadows) since this
  // <emoji-picker> web component sets its own CSS custom properties and never goes through
  // Chakra's style-prop system. Not reactive to a live theme toggle without a remount, unlike
  // the old useColorMode()-based version - an accepted minor gap given how rarely that matters
  // in practice (the picker is closed, not visible, during a theme toggle).
  const colorMode = (typeof document !== 'undefined' && document.body.classList.contains('dark')) ? 'dark' : 'light';

  React.useEffect(() => {
    ref.current.addEventListener('emoji-click', event => {
      onEmojiSelected(event)
    })
    ref.current.skinToneEmoji = '👍'
  }, [])

  const colors = rawSemanticColors;
  const shadows = rawSemanticShadows;

  return <Box
    borderRadius="md"
    overflow="hidden"
    width="max-content"
    css={{
      // Missing `&` meant this entire ~35-property theming block
      // generated no CSS at all (see AllPagesTable.tsx's columnWidthCss
      // for the mechanism) - the emoji-picker-element web component fell
      // back to its own default styling regardless of Athens' actual
      // theme/dark-mode state.
      // Below md the picker is a sheet as wide as the screen.
      mdDown: { width: "100%", "& emoji-picker": { width: "100%" } },
      "& emoji-picker": {
        "--background": colorForMode(colorMode, colors["background.attic"]), // Background of the entire <emoji-picker>

        "--border-color": colorForMode(colorMode, colors["separator.divider"]),
        "--border-size": "1px", // Width of border used in most of the picker

        "--button-active-background": colorForMode(colorMode, colors["interaction.surface.active"]), // Background of an active button
        "--button-hover-background": colorForMode(colorMode, colors["interaction.surface.hover"]), // Background of a hovered button

        "--category-emoji-padding": "var(--emoji-padding)", // Vertical / horizontal padding on category emoji, if you want it to be different from--emoji - padding
        "--category-emoji-size": "var(--emoji-size)", // Width / height of category emoji, if you want it to be different from--emoji - size
        "--category-font-color": colorForMode(colorMode, colors["foreground.secondary"]),	// Font color of custom emoji category headings
        "--category-font-size": "1rem", // Font size of custom emoji category headings

        "--emoji-padding": "0.5rem", // Vertical and horizontal padding on emoji
        "--emoji-size": "1.375rem", // Width and height of all emoji

        "--indicator-color": colorForMode(colorMode, colors["link"]),	// Color of the nav indicator
        "--indicator-height": "3px", // Height of the nav indicator

        "--input-border-color": colorForMode(colorMode, colors["separator.divider"]),
        "--input-border-radius": "0.5rem",
        "--input-border-size": "1px",
        "--input-font-color": colorForMode(colorMode, colors["foreground.primary"]),
        "--input-font-size": "1rem",
        "--input-line-height": "1.5",
        "--input-padding": "0.25rem",
        "--input-placeholder-color": colorForMode(colorMode, colors["foreground.secondary"]),

        "--num-columns": "8", // How many columns to display in the emoji grid

        "--outline-color": colorForMode(colorMode, shadows["focus"]),	// Focus outline color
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
    {/* A sheet on the bottom edge below md, wherever its button is. */}
    <PopoverPositioner css={{ mdDown: {
      position: "fixed !important",
      top: "auto !important",
      bottom: "var(--keyboard-inset) !important",
      left: "0 !important",
      right: "0 !important",
      transform: "none !important",
    } }}>
      <PopoverContent minWidth="max-content" mdDown={{ width: "100%", pb: "var(--safe-area-inset-bottom)" }}>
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

  return <><BackCloses open={open} onClose={onClose} />
  <PopoverRoot
    restoreFocus={false}
    closeOnInteractOutside={false}
    open={open}
    onOpenChange={(details) => { if (!details.open) onClose(); }}
  >
    <PopoverTrigger asChild>
      <Button onClick={onToggle}>{buttonLabel}</Button>
    </PopoverTrigger>
    <EmojiPickerPopoverContent onEmojiSelected={onEmojiSelected} onClose={onClose} />
  </PopoverRoot></>
}
