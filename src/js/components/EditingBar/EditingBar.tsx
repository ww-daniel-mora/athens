import * as React from 'react';
import { Box, Flex, Text } from '@chakra-ui/react';
import {
  ArrowAngleUpLeftIcon,
  ArrowAngleUpRightIcon,
  ChevronDownIcon,
  IndentIcon,
  OutdentIcon,
} from '@/Icons/Icons';

// Bar, plus the safe-area padding it needs only when it ends up on the edge of
// the screen rather than on an on-screen keyboard.
const HEIGHT = 'calc(48px + max(0px, var(--safe-area-inset-bottom) - var(--keyboard-inset)))';

export interface EditingBarProps {
  canOutdent?: boolean;
  canIndent?: boolean;
  canUndo?: boolean;
  canRedo?: boolean;
  onOutdent: () => void;
  onIndent: () => void;
  onUndo: () => void;
  onRedo: () => void;
  onPageLink: () => void;
  onCommand: () => void;
  onHideKeyboard: () => void;
}

// aria-disabled, not disabled: a disabled button gets no mouse events, so a tap
// on it would take focus from the editor and close the keyboard.
const BarButton = ({ label, disabled = false, onClick, children }) => (
  <Box
    as="button"
    // @ts-ignore: Box does not type the props of the element it renders
    type="button"
    aria-label={label}
    aria-disabled={disabled || undefined}
    onClick={disabled ? undefined : onClick}
    position="relative"
    zIndex={0}
    flex="1"
    minWidth={0}
    alignSelf="stretch"
    display="flex"
    alignItems="center"
    justifyContent="center"
    color={disabled ? 'foreground.tertiary' : 'foreground.primary'}
    outline="none"
    // The pressed background and focus ring are painted inset, so that the
    // button itself stays the full size of its share of the bar.
    css={{
      WebkitTapHighlightColor: 'transparent',
      '&::before': { content: '""', position: 'absolute', inset: '4px', borderRadius: 'md', zIndex: -1 },
      '&:active:not([aria-disabled])::before': { bg: 'interaction.surface.active' },
      '&:focus-visible::before': { boxShadow: 'focusInset' },
    }}
  >
    {children}
  </Box>
);

const Divider = () => <Box aria-hidden width="1px" height="24px" bg="separator.divider" />;

const Glyph = ({ children }) => (
  <Text as="span" fontSize="18px" fontWeight="semibold" lineHeight="1" aria-hidden>{children}</Text>
);

/**
 * The bar docked on top of the on-screen keyboard while a block is edited.
 * While it is mounted, --editing-bar-height takes its height off --app-height,
 * so that nothing scrolls or opens underneath it.
 */
export const EditingBar = (props: EditingBarProps) => {
  React.useLayoutEffect(() => {
    const root = document.documentElement;
    root.style.setProperty('--editing-bar-height', HEIGHT);
    // The app just got shorter, maybe over the field being typed in.
    if (document.activeElement?.matches('textarea')) {
      document.activeElement.scrollIntoView({ block: 'nearest', inline: 'nearest' });
    }
    return () => { root.style.removeProperty('--editing-bar-height'); };
  }, []);

  return (
    <Flex
      className="editing-bar"
      role="toolbar"
      aria-label="Editing"
      // Taking the press keeps focus, the caret and the keyboard in the editor.
      onMouseDown={(e: React.MouseEvent) => e.preventDefault()}
      position="fixed"
      left={0}
      right={0}
      bottom="var(--keyboard-inset)"
      zIndex="docked"
      height={HEIGHT}
      paddingBottom="max(0px, var(--safe-area-inset-bottom) - var(--keyboard-inset))"
      paddingLeft="var(--safe-area-inset-left)"
      paddingRight="var(--safe-area-inset-right)"
      alignItems="center"
      bg="background.upper"
      borderTopWidth="1px"
      borderTopStyle="solid"
      borderTopColor="separator.divider"
      userSelect="none"
      animation="fade-in 150ms ease-out"
    >
      <BarButton label="Outdent" disabled={!props.canOutdent} onClick={props.onOutdent}>
        <OutdentIcon boxSize={6} />
      </BarButton>
      <BarButton label="Indent" disabled={!props.canIndent} onClick={props.onIndent}>
        <IndentIcon boxSize={6} />
      </BarButton>
      <Divider />
      <BarButton label="Undo" disabled={!props.canUndo} onClick={props.onUndo}>
        <ArrowAngleUpLeftIcon boxSize={6} />
      </BarButton>
      <BarButton label="Redo" disabled={!props.canRedo} onClick={props.onRedo}>
        <ArrowAngleUpRightIcon boxSize={6} />
      </BarButton>
      <Divider />
      <BarButton label="Insert page link" onClick={props.onPageLink}>
        <Glyph>[[</Glyph>
      </BarButton>
      <BarButton label="Commands" onClick={props.onCommand}>
        <Glyph>/</Glyph>
      </BarButton>
      <Divider />
      <BarButton label="Hide keyboard" onClick={props.onHideKeyboard}>
        <ChevronDownIcon boxSize={6} />
      </BarButton>
    </Flex>
  );
};
