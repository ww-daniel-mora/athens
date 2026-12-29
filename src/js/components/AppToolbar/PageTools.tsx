import * as React from 'react';
import { Box, Button, ButtonProps, Text } from '@chakra-ui/react';
import { ChatBubbleFillIcon, ChatBubbleIcon, RightSidebarIcon } from '@/Icons/Icons';
import { DictationStage, dictationButton } from '@/Dictation/dictationButton';
import { LayoutContext } from '@/Layout/useLayoutState';
import { PartButton } from '@/MenuParts/PartButton';
import { reusableToast } from '@/utils/reusableToast';
import { SimpleTooltip } from '@/utils/SimpleTooltip';
import { toaster } from '@/utils/toaster';

/** `line` for the lines at the top, `bar` for the bar at the bottom. */
type Shape = 'line' | 'bar';

interface PageButtonProps extends ButtonProps {
  /** The accessible name and the tooltip. It has `word` in it. */
  name: string;
  keys?: string;
  word: string;
}

/** A button of the page's line: an icon, and a word where the line has room for it. */
const PageButton = ({ name, keys, word, children, ...rest }: PageButtonProps) => (
  <SimpleTooltip label={keys ? `${name} (${keys})` : name}>
    <Button aria-label={name} px={2} gap={1.5} backgroundImage="var(--athens-button-image)" boxShadow="var(--athens-button-shadow)" border="var(--athens-button-edge)" {...rest}>
      {children}
      <Text as="span" css={{ display: 'none', '@container page-line (min-width: 34rem)': { display: 'inline' } }}>
        {word}
      </Text>
    </Button>
  </SimpleTooltip>
);

export interface DictateButtonProps {
  shape?: Shape;
  /** What the button shows. */
  stage: DictationStage;
  /** The keys that do the same, as the user reads them. */
  keys?: string;
  onClick(): void;
}

/** The microphone. In the bar it is the largest button. */
export const DictateButton = ({ shape = 'line', stage, keys, onClick }: DictateButtonProps) => {
  const { name, label, color, disabled, Icon } = dictationButton(stage);
  const shared = {
    className: 'dictation-button',
    'aria-disabled': disabled || undefined,
    // Taking the press keeps focus and the caret in the editor.
    onMouseDown: (e: React.MouseEvent) => e.preventDefault(),
    onClick: disabled ? undefined : onClick,
  };
  if (shape === 'bar') {
    return (
      <Button
        {...shared}
        aria-label={name}
        variant="ghost"
        colorPalette="subtle"
        flexDirection="column"
        flexShrink={0}
        gap={0.5}
        height="auto"
        minWidth="5.5rem"
        px={1}
        // It stands out of the bar.
        marginTop="-1.75rem"
        fontSize="xs"
        color={disabled ? 'foreground.tertiary' : 'foreground.primary'}
        bg="transparent"
        _hover={{ bg: 'transparent' }}
      >
        <Box
          as="span"
          display="grid"
          placeItems="center"
          boxSize="4rem"
          borderRadius="full"
          boxShadow="0 0 0 4px var(--athens-menu)"
          color={color ?? (disabled ? 'foreground.tertiary' : 'accentContrast')}
          bg={color || disabled ? 'background.upper' : 'accent'}
        >
          <Icon boxSize={7} />
        </Box>
        <Box as="span" lineHeight="1.2">{label}</Box>
      </Button>
    );
  }
  return (
    <PageButton
      {...shared}
      name={name}
      keys={keys}
      word={label}
      {...(disabled ? { color: 'foreground.tertiary' }
        : color ? { color, 'data-active': true }
          : { color: 'accentContrast', bg: 'accent', _hover: { bg: 'accent', opacity: 0.9 }, ml: 1 })}
    >
      <Icon />
    </PageButton>
  );
};

export interface PageToolsProps {
  shape?: Shape;
  /** The others who look at this page. */
  people?: React.ReactNode;
  /** Whether comments are shown. */
  isShowComments?: boolean;
  /** Leave out when the instance has no comments. */
  onClickComments?(): void;
  isRightSidebarOpen: boolean;
  onPressRightSidebarToggle(): void;
}

/** What is about the page that is open: who is on it, its comments, and the right sidebar. */
export const PageTools = ({ shape = 'line', people, isShowComments, onClickComments, ...sidebar }: PageToolsProps) => {
  const { isNarrowViewport, mobileRightDrawerOpen, setMobileRightDrawerOpen } = React.useContext(LayoutContext);
  const toast = React.useRef(null);

  // On a narrow screen the right sidebar is a drawer, and opening it does not
  // change the saved setting of the docked one.
  const isSidebarShown = isNarrowViewport ? mobileRightDrawerOpen : sidebar.isRightSidebarOpen;
  const toggleSidebar = isNarrowViewport
    ? () => setMobileRightDrawerOpen(!mobileRightDrawerOpen)
    : sidebar.onPressRightSidebarToggle;
  const toggleComments = () => {
    onClickComments!();
    reusableToast(toaster, toast, {
      title: isShowComments ? 'Comments hidden' : 'Comments shown',
      type: 'info',
      duration: 5000,
    });
  };

  const commentsName = isShowComments ? 'Hide comments' : 'Show comments';
  const CommentsIcon = isShowComments ? ChatBubbleFillIcon : ChatBubbleIcon;
  const sidebarName = isSidebarShown ? 'Hide right sidebar' : 'Show right sidebar';
  if (shape === 'bar') {
    return (
      <>
        {people}
        {onClickComments && <PartButton shape="bar" word="Comments" name={commentsName} icon={CommentsIcon} onClick={toggleComments} />}
        <PartButton shape="bar" word="Sidebar" name={sidebarName} icon={RightSidebarIcon} onClick={toggleSidebar} />
      </>
    );
  }
  return (
    <>
      {people}
      {onClickComments && (
        <PageButton name={commentsName} word="Comments" onClick={toggleComments}><CommentsIcon /></PageButton>
      )}
      <PageButton name={sidebarName} word="Sidebar" data-active={isSidebarShown || undefined} onClick={toggleSidebar}>
        <RightSidebarIcon />
      </PageButton>
    </>
  );
};
