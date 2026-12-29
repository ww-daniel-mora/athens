import * as React from 'react';
import { Box, Button, Center, Flex, IconButton, Text } from '@chakra-ui/react';
import { CheckmarkIcon, XmarkIcon } from '@/Icons/Icons';
import { scrollingAncestor } from '@/hooks/useVisualViewport';
import { isTextField } from '@/utils/isTextField';
import { blocksOf, markWords, MarkedWords } from './marks';

export interface LinkOffer extends MarkedWords {
  /** The page that the link would lead to. */
  title: string;
  /** Whether the link would make the page. */
  new: boolean;
}

export interface LinkOffersProps {
  /** The block that has the words. */
  uid: string;
  offers: LinkOffer[];
  onPick: (title: string, picked: boolean) => void;
  onLink: () => void;
  onClose: () => void;
}

/** Scrolls until `card` covers nothing of `block`, or the block is at the top of the page. */
const keepAbove = (block: Element, card: Element) => {
  const page = scrollingAncestor(block);
  const { top, bottom } = block.getBoundingClientRect();
  const hidden = bottom - card.getBoundingClientRect().top + 8;
  if (page && hidden > 0) page.scrollBy({ top: Math.min(hidden, top - page.getBoundingClientRect().top) });
};

/** Not a real checkbox: that would take the focus, and with it the keyboard of a phone. */
const Offer: React.FC<LinkOffer & Pick<LinkOffersProps, 'onPick'>> = ({ title, said, picked, new: isNew, onPick }) => (
  <Flex
    as="button"
    role="checkbox"
    aria-checked={picked}
    onClick={() => onPick(title, !picked)}
    width="100%"
    minHeight="var(--touch-target)"
    alignItems="center"
    gap={3}
    paddingInline={3}
    paddingBlock={1}
    textAlign="start"
    borderTopWidth="1px"
    borderColor="separator.divider"
    cursor="pointer"
    _hover={{ bg: 'interaction.surface.hover' }}
  >
    <Center
      aria-hidden
      flexShrink={0}
      boxSize={5}
      borderRadius="sm"
      borderWidth="1px"
      borderColor={picked ? 'highlight' : 'foreground.secondary'}
      bg={picked ? 'highlight' : 'transparent'}
      color="highlightContrast"
    >
      {picked && <CheckmarkIcon />}
    </Center>
    <Box minWidth={0}>
      <Text as="span" display="block" fontSize="sm" lineHeight="1.25rem">{title}</Text>
      {(isNew || said !== title) && (
        <Text as="span" display="block" fontSize="xs" lineHeight="1rem" color="foreground.secondary">
          {isNew ? 'new page' : `you said “${said}”`}
        </Text>
      )}
    </Box>
  </Flex>
);

/** Offers links for words that were dictated, over the page, and marks the words in their block. */
export const LinkOffers = ({ uid, offers, onPick, onLink, onClose }: LinkOffersProps) => {
  const card = React.useRef<HTMLDivElement>(null);
  const picked = offers.filter(offer => offer.picked).length;

  React.useEffect(() => markWords(uid, offers), [uid, offers]);

  // The messages stay above the card, and so does the block, unless someone writes elsewhere.
  React.useLayoutEffect(() => {
    const root = document.documentElement;
    const measure = () => root.style.setProperty('--link-offers-height', `${card.current?.offsetHeight ?? 0}px`);
    const sizes = new ResizeObserver(measure);
    sizes.observe(card.current!);
    measure();
    const block = blocksOf(uid).at(-1);
    const writing = document.activeElement;
    if (block && (!isTextField(writing) || block.contains(writing))) keepAbove(block, card.current!);
    return () => {
      sizes.disconnect();
      root.style.removeProperty('--link-offers-height');
    };
  }, [uid]);

  return (
    <Box
      ref={card}
      className="link-offers"
      role="group"
      aria-label="Links to pages"
      // Taking the press keeps focus, the caret and the keyboard in the editor.
      onMouseDown={(e: React.MouseEvent) => e.preventDefault()}
      position="fixed"
      left="50%"
      transform="translateX(-50%)"
      bottom="calc(var(--keyboard-inset) + max(var(--bottom-bar-height), var(--safe-area-inset-bottom)) + 0.75rem)"
      zIndex="docked"
      width="min(352px, calc(100vw - 1rem))"
      borderRadius="md"
      bg="background.upper"
      color="foreground.primary"
      borderWidth="1px"
      borderStyle="solid"
      borderColor="separator.border"
      boxShadow="page"
      userSelect="none"
      animation="fade-in 150ms ease-out"
    >
      <Flex alignItems="center" padding={1} paddingInlineStart={3}>
        <Text role="status" flex="1" fontSize="sm" fontWeight="medium">Link to these pages?</Text>
        <IconButton size="sm" variant="ghost" aria-label="Close" color="foreground.secondary" onClick={onClose}>
          <XmarkIcon />
        </IconButton>
      </Flex>
      <Box maxHeight="min(15rem, 35vh)" overflowY="auto" overscrollBehavior="contain">
        {offers.map(offer => <Offer key={offer.title} {...offer} onPick={onPick} />)}
      </Box>
      <Flex justifyContent="flex-end" padding={1} borderTopWidth="1px" borderColor="separator.divider">
        <Button
          size="sm"
          bg="highlight"
          color="highlightContrast"
          fontWeight="semibold"
          disabled={picked === 0}
          onClick={onLink}
        >
          {picked === 0 ? 'Link' : `Link ${picked}`}
        </Button>
      </Flex>
    </Box>
  );
};
