import * as React from 'react';
import { Box, Flex, Text } from '@chakra-ui/react';

export interface SentenceProps {
  // Pre-composed content, in reading order - a plain string renders as
  // prose; anything else (typically a FieldSlot-wrapped picker) renders
  // as-is. Building each item (including which ones are FieldSlot-wrapped
  // blanks vs literal prose) is the caller's job, matching how FieldSlot
  // stays a presentational shell with all domain logic living in CLJS -
  // this component only knows how to lay the
  // items out, never what they mean.
  items: React.ReactNode[];
  onKeyDown?: (e: React.KeyboardEvent) => void;
}

// Splits the items after each blank. Words that follow the last blank stay with
// it.
const toLines = (items: React.ReactNode[]) => {
  const lines: React.ReactNode[][] = [];
  let line: React.ReactNode[] = [];
  items.forEach(item => {
    line.push(item);
    if (typeof item !== 'string') {
      lines.push(line);
      line = [];
    }
  });
  if (lines.length) lines[lines.length - 1].push(...line);
  else lines.push(line);
  return lines;
};

// Punctuation joins the words to their neighbours in a sentence. A stacked line
// has none, so it is left out there.
const words = (text: string) => {
  if (text === '.') return <Box as="span" display={{ base: 'none', md: 'inline' }}>.</Box>;
  if (!text.startsWith(', ')) return text;
  return <>
    <Box as="span" display={{ base: 'none', md: 'inline' }}>, </Box>
    {text.slice(2)}
  </>;
};

// The mad-libs "sentence" layout the query block's config row uses - prose
// interleaved with blanks (a typed block's tab-through is a slot rail
// instead, which doesn't fit this shape). From md up it reads as one baseline
// aligned, locally wrapping sentence. Below md each blank has its own line, under its words.
export const Sentence = (props: SentenceProps) => {
  const { items, onKeyDown } = props;

  return (
    <Flex
      wrap="wrap"
      align="baseline"
      gap={1.5}
      rowGap={2}
      onKeyDown={onKeyDown}
    >
      {toLines(items).map((line, i) => (
        <Flex
          key={i}
          className="sentence-line"
          display={{ base: 'flex', md: 'contents' }}
          flexDirection="column"
          width="100%"
          gap={1}
        >
          {line.map((item, j) =>
            typeof item === 'string' ? (
              <Text key={j} as="span" color="foreground.secondary">
                {words(item)}
              </Text>
            ) : (
              <React.Fragment key={j}>{item}</React.Fragment>
            )
          )}
        </Flex>
      ))}
    </Flex>
  );
};
