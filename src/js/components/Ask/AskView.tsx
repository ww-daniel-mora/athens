import * as React from 'react';
import { Box, Button, Flex, IconButton, Spinner, Text, Textarea, VStack } from '@chakra-ui/react';
import { ChevronLeftIcon, SearchIcon } from '@/Icons/Icons';
import { BoxLine } from './BoxLine';

export interface Source {
  uid: string;
  text: string;
  page: string;
}

export interface AskViewProps {
  graphName: string;
  /** The model that writes the answers, and where it runs. */
  model: string;
  host: string;
  /** What is in the field at first. */
  words: string;
  /** Nothing before the first question. */
  stage?: 'working' | 'answered' | 'failed';
  /** The question that `stage` is about. */
  question?: string;
  /** What fits the question, before there is an answer. */
  found?: Source[];
  /** The answer, with numbers like `[1]` for `sources`. Nothing when no note fits. */
  answer?: string | null;
  sources?: Source[];
  /** Looking further after the first answer. */
  further?: 'working' | 'done' | 'failed';
  problem?: string;
  /** The keys of search, for people with a keyboard. */
  searchKeys: string;
  /** Says what is in the field, after each change. */
  onType: (words: string) => void;
  onAsk: (question: string) => void;
  onFurther: () => void;
  onStop: () => void;
  onOpen: (uid: string, event: React.MouseEvent) => void;
  /** Goes to search. */
  onSearch: () => void;
  onClose: () => void;
}

export const ASK_FIELD = 'ask-input';

const Number: React.FC<{ value: number }> = ({ value }) => (
  <Flex
    as="span"
    display="inline-flex"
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
const Answer: React.FC<{ text: string; sources: Source[]; onOpen: AskViewProps['onOpen'] }> = ({ text, sources, onOpen }) => (
  <Text fontSize="lg" lineHeight="1.6" whiteSpace="pre-wrap" overflowWrap="anywhere">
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

const Sources: React.FC<{ title: string; items: Source[]; areNumbered?: boolean; onOpen: AskViewProps['onOpen'] }> = ({
  title, items, areNumbered, onOpen,
}) => {
  const id = React.useId();
  if (items.length === 0) return null;
  return (
    <VStack as="section" aria-labelledby={id} align="stretch" gap={1} paddingInline={3} paddingBottom={3}>
      <Text as="h3" id={id} fontSize="xs" fontWeight="semibold" color="foreground.secondary" paddingInline={3} paddingBlock={1}>
        {title}
      </Text>
      {items.map(({ uid, text, page }, i) => (
        <Button
          key={uid}
          variant="ghost"
          height="auto"
          minHeight="var(--touch-target)"
          justifyContent="flex-start"
          alignItems="flex-start"
          gap={3}
          paddingInline={3}
          paddingBlock={2}
          fontWeight="normal"
          textAlign="start"
          whiteSpace="normal"
          onClick={event => onOpen(uid, event)}
        >
          {areNumbered && <Number value={i + 1} />}
          <Box minWidth={0} flex="1 1 0">
            <Text lineClamp={3} overflowWrap="anywhere">{text}</Text>
            <Text color="foreground.secondary" fontSize="sm">{page}</Text>
          </Box>
        </Button>
      ))}
    </VStack>
  );
};

const Quiet: React.FC<React.PropsWithChildren> = ({ children }) => (
  <Text fontSize="sm" color="foreground.secondary">{children}</Text>
);

/** The view of the search box in which a language model answers from the notes. */
export const AskView: React.FC<AskViewProps> = ({
  graphName, model, host, words: firstWords, stage, question = '', found = [], answer, sources = [], further, problem,
  searchKeys, onType, onAsk, onFurther, onStop, onOpen, onSearch, onClose,
}) => {
  const [words, setWords] = React.useState(firstWords);
  const typed = words.trim();
  const isWorking = stage === 'working' || further === 'working';
  // The same question again is for after a failure.
  const canAsk = typed !== '' && !(isWorking && typed === question);
  const ask = () => { if (canAsk) onAsk(typed); };

  const onKeyDown = (event: React.KeyboardEvent) => {
    // Enter also ends a word in an input method, for example for Japanese.
    if (event.key !== 'Enter' || event.shiftKey || event.nativeEvent.isComposing) return;
    event.preventDefault();
    ask();
  };

  return (
    <>
      <Box flexShrink={0} padding={{ base: 2, md: 4 }} borderBottomWidth="1px" borderColor="separator.divider">
        <Flex alignItems="center" gap={1} marginBottom={2} paddingInline={{ base: 0, md: 1 }}>
          <IconButton aria-label="Close" variant="ghost" colorPalette="subtle" display={{ base: 'inline-flex', md: 'none' }} onClick={onClose}>
            <ChevronLeftIcon boxSize={6} />
          </IconButton>
          <Text as="h2" id="ask-title" fontSize="sm" fontWeight="semibold" color="foreground.secondary" lineClamp={1}>
            {`Ask about ${graphName}`}
          </Text>
        </Flex>
        <Flex
          alignItems="flex-end"
          gap={2}
          padding={1.5}
          borderWidth="1px"
          borderColor="separator.border"
          borderRadius="md"
          bg="background.upper"
          _focusWithin={{ boxShadow: 'focus', borderColor: 'transparent' }}
        >
          <Textarea
            id={ASK_FIELD}
            aria-label="Your question"
            placeholder="Who, what, when, how much…"
            value={words}
            maxLength={1000}
            rows={1}
            autoresize
            enterKeyHint="send"
            border={0}
            outline="none"
            bg="none"
            fontSize="lg"
            minHeight="2.5rem"
            maxHeight="8rem"
            paddingInline={2}
            paddingBlock={1.5}
            _focus={{ boxShadow: 'none' }}
            onChange={event => { setWords(event.target.value); onType(event.target.value); }}
            onKeyDown={onKeyDown}
          />
          <Button onClick={ask} disabled={!canAsk} flexShrink={0}>Ask</Button>
        </Flex>
      </Box>

      <VStack align="stretch" gap={0} flex="1 1 auto" minHeight={0} overflowY="auto">
        <VStack align="flex-start" gap={2} padding={{ base: 4, md: 6 }} paddingBottom={4} role="status">
          {!stage && (
            <Quiet>
              {'Your question and the blocks that fit it go to the language model at '}
              <Text as="span" fontWeight="semibold" color="foreground.primary">{host}</Text>
              . Nothing in your notes is changed.
            </Quiet>
          )}
          {stage === 'working' && (
            <Flex alignItems="center" gap={3} width="100%">
              <Spinner size="sm" />
              <Text flex="1 1 0">Reading what fits…</Text>
              <Button size="sm" variant="subtle" onClick={onStop}>Stop</Button>
            </Flex>
          )}
          {stage === 'failed' && (
            <>
              <Text>{problem ?? 'The server did not answer.'}</Text>
              <Quiet>Search still works.</Quiet>
              <Button size="sm" variant="subtle" onClick={() => onAsk(question)}>Try again</Button>
            </>
          )}
          {stage === 'answered' && !answer && <Text>Nothing in your notes fits this question.</Text>}
          {stage === 'answered' && answer && (
            <>
              <Answer text={answer} sources={sources} onOpen={onOpen} />
              <Quiet>
                {sources.length > 0
                  ? `Written by ${model} from the blocks below. It can be wrong, so check them.`
                  : `Written by ${model}. It names no block that it is from, so check it.`}
              </Quiet>
              {further === 'working' ? (
                <Flex alignItems="center" gap={3}>
                  <Button size="sm" variant="subtle" onClick={onStop}>Stop</Button>
                  <Spinner size="sm" />
                  <Quiet>Looking further…</Quiet>
                </Flex>
              ) : (
                <Flex alignItems="center" gap={3} flexWrap="wrap">
                  <Button size="sm" variant="subtle" onClick={onFurther}>Look further</Button>
                  {further === 'done' && <Quiet>This is the fuller answer.</Quiet>}
                  {further === 'failed' && <Quiet>{`No fuller answer. ${problem ?? 'The server did not answer.'}`}</Quiet>}
                </Flex>
              )}
            </>
          )}
        </VStack>
        {stage === 'answered' && sources.length > 0
          ? <Sources title="From these blocks" items={sources} areNumbered onOpen={onOpen} />
          : stage && <Sources title="Found in your notes" items={found} onOpen={onOpen} />}
      </VStack>

      <BoxLine
        icon={SearchIcon}
        does={typed ? 'Search for' : 'Search instead'}
        words={typed}
        keys={searchKeys}
        onClick={onSearch}
      />
    </>
  );
};
