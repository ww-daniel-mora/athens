import * as React from 'react';
import { Flex, Text } from '@chakra-ui/react';

export interface SentenceProps {
  // Pre-composed content, in reading order - a plain string renders as
  // prose; anything else (typically a FieldSlot-wrapped picker) renders
  // as-is. Building each item (including which ones are FieldSlot-wrapped
  // blanks vs literal prose) is the caller's job, matching how
  // TaskSurface/FieldSlot stay presentational shells with all domain
  // logic living in CLJS - this component only knows how to lay the
  // items out, never what they mean.
  items: React.ReactNode[];
  onKeyDown?: (e: React.KeyboardEvent) => void;
}

// The mad-libs "sentence" layout Board's config row needed and Task never
// did - Task's own sentence is really TaskSurface's title+metadata-rail
// slot model, which doesn't fit prose-interleaved-with-blanks. Baseline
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
