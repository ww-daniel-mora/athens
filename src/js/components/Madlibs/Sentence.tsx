import * as React from 'react';
import { Flex, Text } from '@chakra-ui/react';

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

// The mad-libs "sentence" layout the query block's config row uses - prose
// interleaved with blanks (a typed block's tab-through is a slot rail
// instead, which doesn't fit this shape). Baseline
// alignment and local wrapping per ATHENS_DESIGN_LANGUAGE.md's own
// foundation ("rows align to the text baseline and wrap locally").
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
      {items.map((item, i) =>
        typeof item === 'string' ? (
          <Text key={i} as="span" color="foreground.secondary">
            {item}
          </Text>
        ) : (
          <React.Fragment key={i}>{item}</React.Fragment>
        )
      )}
    </Flex>
  );
};
