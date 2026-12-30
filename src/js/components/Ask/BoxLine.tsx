import * as React from 'react';
import { Box, Button, Text } from '@chakra-ui/react';

export interface BoxLineProps {
  icon: React.ElementType;
  does: string;
  /** What it does it with. */
  words: string;
  /** Its shortcut, for people with a keyboard. */
  keys: string;
  /** Whether it is worth a look, and not only a way back. */
  isTinted?: boolean;
  onClick: () => void;
}

/** The last line of the search box, in one place, which leads to its other view. */
export const BoxLine: React.FC<BoxLineProps> = ({ icon: Glyph, does, words, keys, isTinted, onClick }) => (
  <Button
    className="box-line"
    variant="ghost"
    width="100%"
    height="auto"
    minHeight="3.25rem"
    flexShrink={0}
    marginTop="auto"
    justifyContent="flex-start"
    gap={3}
    paddingInline={{ base: 5, md: 6 }}
    borderRadius={0}
    borderTopWidth="1px"
    borderColor="separator.divider"
    bg={isTinted ? 'interaction.surface' : undefined}
    // The field keeps the focus, and a phone its keyboard, until the other view is there.
    onMouseDown={event => event.preventDefault()}
    onClick={onClick}
  >
    <Glyph />
    <Text as="span" flexShrink={0}>{does}</Text>
    {words && <Text as="span" fontWeight="normal" truncate>{`“${words}”`}</Text>}
    <Box
      as="span"
      marginInlineStart="auto"
      flexShrink={0}
      fontSize="sm"
      fontWeight="normal"
      color="foreground.secondary"
      css={{ '@media (pointer: coarse)': { display: 'none' } }}
    >
      {keys}
    </Box>
  </Button>
);
