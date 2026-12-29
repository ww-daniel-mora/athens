import * as React from 'react';
import { Box, Flex, Text } from '@chakra-ui/react';
import {
  ArrowAngleUpLeftIcon,
  ArrowAngleUpRightIcon,
  ChevronDownIcon,
  IndentIcon,
  OutdentIcon,
} from '@/Icons/Icons';
import { DictationStage, dictationButton } from '@/Dictation/dictationButton';
import { insetPress } from '@/utils/insetPress';
import { revealFocusedField } from '../hooks/useVisualViewport';

export interface EditingBarProps {
  canOutdent?: boolean;
  canIndent?: boolean;
  canUndo?: boolean;
  canRedo?: boolean;
  /** What the microphone button shows. Leave out when there is no dictation. */
  dictation?: DictationStage | null;
  onOutdent: () => void;
  onIndent: () => void;
  onUndo: () => void;
  onRedo: () => void;
  onPageLink: () => void;
  onCommand: () => void;
  onDictate?: () => void;
  onHideKeyboard: () => void;
}

interface BarButtonProps {
  label: string;
  disabled?: boolean;
  color?: string;
  onClick?: () => void;
  children: React.ReactNode;
}

// aria-disabled, not disabled: a disabled button gets no mouse events, so a tap
// on it would take focus from the editor and close the keyboard.
const BarButton = ({ label, disabled = false, color, onClick, children }: BarButtonProps) => (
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
    color={disabled ? 'foreground.tertiary' : color ?? 'foreground.primary'}
    outline="none"
    css={insetPress('4px')}
  >
    {children}
  </Box>
);

const Divider = () => <Box aria-hidden width="1px" height="24px" bg="separator.divider" />;

const Glyph = ({ children }) => (
  <Text as="span" fontSize="18px" fontWeight="semibold" lineHeight="1" aria-hidden>{children}</Text>
);

/**
 * The bar docked on top of the on-screen keyboard while a block is edited. See
 * --bottom-bar-height in the theme for how the page makes room for it.
 */
export const EditingBar = (props: EditingBarProps) => {
  React.useLayoutEffect(() => {
    // The app just got shorter, maybe over the field being typed in.
    revealFocusedField('auto');
  }, []);

  const dictation = props.dictation && dictationButton(props.dictation);

  return (
    <Flex
      // The theme, useVisualViewport and athens.features.bottom-bar.core find the
      // bar by these.
      className="bottom-bar chakra-theme menu-letters menu-surface editing-bar"
      role="toolbar"
      aria-label="Editing"
      // Taking the press keeps focus, the caret and the keyboard in the editor.
      onMouseDown={(e: React.MouseEvent) => e.preventDefault()}
      position="fixed"
      left={0}
      right={0}
      bottom="var(--keyboard-inset)"
      zIndex="docked"
      height="var(--editing-bar-height)"
      paddingBottom="max(0px, var(--safe-area-inset-bottom) - var(--keyboard-inset))"
      paddingLeft="var(--safe-area-inset-left)"
      paddingRight="var(--safe-area-inset-right)"
      alignItems="center"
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
      {dictation && (
        <BarButton label={dictation.name} disabled={dictation.disabled} color={dictation.color} onClick={props.onDictate}>
          <dictation.Icon boxSize={6} />
        </BarButton>
      )}
      <Divider />
      <BarButton label="Hide keyboard" onClick={props.onHideKeyboard}>
        <ChevronDownIcon boxSize={6} />
      </BarButton>
    </Flex>
  );
};
