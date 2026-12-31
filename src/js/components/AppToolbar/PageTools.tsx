import * as React from 'react';
import { Badge, Box, Button, ButtonProps, Text } from '@chakra-ui/react';
import { PinIcon } from '@/Icons/Icons';
import { DictationStage, dictationButton } from '@/Dictation/dictationButton';
import { LayoutContext } from '@/Layout/useLayoutState';
import { PartButton } from '@/MenuParts/PartButton';
import { SimpleTooltip } from '@/utils/SimpleTooltip';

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
  /** Whether the panel at the right is open on a wide screen. */
  isKeptShown: boolean;
  /** Opens or closes that panel. */
  onToggleKept(): void;
}

/** What is about the page that is open: who is on it, and the pages kept open beside it, when there are some. */
export const PageTools = ({ shape = 'line', people, isKeptShown, onToggleKept }: PageToolsProps) => {
  const { isNarrowViewport, isKeptOpen, setKeptOpen, keptCount } = React.useContext(LayoutContext);
  // On a narrow screen they are a card over the page, which does not change the saved setting of the panel.
  const isShown = isNarrowViewport ? isKeptOpen : isKeptShown;
  const pin = keptCount > 0 && {
    name: `Kept open, ${keptCount}`,
    'aria-expanded': isShown,
    // To read one page while writing in another.
    'data-keeps-editing': true,
    onMouseDown: (event: React.MouseEvent) => event.preventDefault(),
    onClick: isNarrowViewport ? () => setKeptOpen(!isKeptOpen) : onToggleKept,
  };
  return (
    <>
      {people}
      {pin && (shape === 'bar'
        ? <PartButton shape="bar" word="Kept open" icon={PinIcon} badge={String(keptCount)} {...pin} />
        : (
          <PageButton word="Kept open" data-active={isShown || undefined} position="relative" {...pin}>
            <PinIcon />
            <Badge
              bg="badge"
              color="badgeContrast"
              size="xs"
              aria-hidden
              {...(isNarrowViewport && { position: 'absolute', top: '2px', right: 0 })}
            >
              {keptCount}
            </Badge>
          </PageButton>
        ))}
    </>
  );
};
