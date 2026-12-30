import * as React from 'react';
import { Box, Button, Flex, Skeleton, Text, VStack } from '@chakra-ui/react';

export interface Source {
  uid: string;
  text: string;
  page: string;
}

export interface AnswerCardProps {
  /** The model that writes the answer, and where it runs. */
  model: string;
  host: string;
  stage: 'working' | 'answered' | 'failed';
  /** The answer, with numbers like `[1]` for `sources`. Nothing when no note fits. */
  answer?: string | null;
  sources?: Source[];
  /** Looking further after the first answer. */
  further?: 'working' | 'done' | 'failed';
  problem?: string;
  onAgain: () => void;
  onFurther: () => void;
  onStop: () => void;
  onOpen: (uid: string, event: React.MouseEvent) => void;
}

const Number: React.FC<{ value: number }> = ({ value }) => (
  <Flex
    as="span"
    display="inline-flex"
    flexShrink={0}
    minWidth="1.25rem"
    height="1.25rem"
    paddingInline={1}
    alignItems="center"
    justifyContent="center"
    borderRadius="sm"
    bg="interaction.surface.active"
    fontSize="xs"
    fontWeight="bold"
    lineHeight="1"
  >
    {value}
  </Flex>
);

/** The text of an answer. Each number leads to its block. Nothing else in it is more than text. */
const Answer: React.FC<{ text: string; sources: Source[]; onOpen: AnswerCardProps['onOpen'] }> = ({ text, sources, onOpen }) => (
  <Text lineHeight="1.6" whiteSpace="pre-wrap" overflowWrap="anywhere">
    {text.split(/(\[\d+\])/).map((part, i) => {
      const value = i % 2 === 1 ? parseInt(part.slice(1), 10) : 0;
      const source = sources[value - 1];
      if (!source) return part;
      return (
        <Box
          as="button"
          key={i}
          display="inline-block"
          verticalAlign="0.1em"
          cursor="pointer"
          borderRadius="sm"
          aria-label={`Block ${value}: ${source.text}`}
          onClick={(event: React.MouseEvent) => onOpen(source.uid, event)}
        >
          <Number value={value} />
        </Box>
      );
    })}
  </Text>
);

const SourceRow: React.FC<{ source: Source; value: number; onOpen: AnswerCardProps['onOpen'] }> = ({ source, value, onOpen }) => (
  <Button
    variant="ghost"
    width="100%"
    height="auto"
    minHeight="var(--touch-target)"
    flexShrink={0}
    justifyContent="flex-start"
    alignItems="flex-start"
    gap={3}
    paddingInline={1}
    paddingBlock={1.5}
    fontWeight="normal"
    textAlign="start"
    whiteSpace="normal"
    onClick={event => onOpen(source.uid, event)}
  >
    <Number value={value} />
    <Box minWidth={0} flex="1 1 0">
      <Text lineClamp={2} overflowWrap="anywhere">{source.text}</Text>
      <Text color="foreground.secondary" fontSize="sm">{source.page}</Text>
    </Box>
  </Button>
);

const serverIsAway = 'The server did not answer.';

/** An answer from the notes, as a row of the search box. */
export const AnswerCard: React.FC<AnswerCardProps> = ({
  model, host, stage, answer, sources = [], further, problem, onAgain, onFurther, onStop, onOpen,
}) => {
  const isAnswered = stage === 'answered' && !!answer;
  const isWorking = stage === 'working' || further === 'working';
  const says = () => {
    if (further === 'working') return 'Looking further…';
    if (further === 'failed') return `No fuller answer. ${problem ?? serverIsAway}`;
    if (stage === 'working') return `Asking ${model} at ${host}`;
    if (isAnswered) return `By ${model}. ${sources.length > 0 ? 'Check the notes above.' : 'No source named. Check it.'}`;
    return null;
  };

  return (
    // Always as high, so that the rows below stay where they are when the answer comes.
    <Flex
      data-row=""
      role="group"
      aria-label="Answer"
      direction="column"
      flexShrink={0}
      height={{ base: '14rem', md: '11.5rem' }}
      borderWidth="1px"
      borderColor="separator.divider"
      borderRadius="md"
    >
      <VStack align="stretch" gap={1} flex="1 1 0" minHeight={0} overflowY="auto" paddingInline={3} paddingTop={3} role="status">
        {stage === 'working' && (
          <VStack align="stretch" gap={3} paddingTop={1}>
            <Text srOnly>Reading your notes</Text>
            <Skeleton height="1rem" />
            <Skeleton height="1rem" width="70%" />
          </VStack>
        )}
        {stage === 'failed' && <Text>{problem ?? serverIsAway}</Text>}
        {stage === 'answered' && !answer && <Text>Nothing in your notes fits this question.</Text>}
        {isAnswered && (
          <>
            <Answer text={answer} sources={sources} onOpen={onOpen} />
            {sources.map((source, i) => <SourceRow key={source.uid} source={source} value={i + 1} onOpen={onOpen} />)}
          </>
        )}
      </VStack>
      <Flex alignItems="center" gap={3} padding={3} flexShrink={0}>
        {isWorking && <Button size="sm" variant="subtle" onClick={onStop}>Stop</Button>}
        {stage === 'failed' && <Button size="sm" variant="subtle" onClick={onAgain}>Try again</Button>}
        {isAnswered && !isWorking && <Button size="sm" variant="subtle" onClick={onFurther}>Look further</Button>}
        <Text fontSize="sm" color="foreground.secondary" flex="1 1 0" minWidth={0}>{says()}</Text>
      </Flex>
    </Flex>
  );
};
