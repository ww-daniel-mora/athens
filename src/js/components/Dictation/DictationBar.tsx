import * as React from 'react';
import { Box, Button, Flex, Spinner, Text } from '@chakra-ui/react';
import { MicrophoneIcon } from '@/Icons/Icons';

export interface DictationBarProps {
  stage: 'asking' | 'listening' | 'writing' | 'failed';
  /** When it began to listen, in milliseconds since 1970. */
  startedAt?: number | null;
  /** The milliseconds after which it stops listening. */
  longest: number;
  /** What went wrong, when it failed. */
  problem?: string | null;
  onDone: () => void;
  onRetry: () => void;
  onCancel: () => void;
}

const clock = (milliseconds: number) => {
  const seconds = Math.max(0, Math.floor(milliseconds / 1000));
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
};

const Elapsed = ({ since, longest }: { since: number; longest: number }) => {
  const [now, setNow] = React.useState(Date.now);
  React.useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 250);
    return () => clearInterval(timer);
  }, []);
  return (
    <Text as="span" color="foreground.secondary" fontVariantNumeric="tabular-nums" whiteSpace="nowrap">
      {clock(Math.min(now - since, longest))} of {clock(longest)}
    </Text>
  );
};

const words = {
  asking: 'Waiting for the microphone',
  listening: 'Listening',
  writing: 'Writing it down',
  failed: 'No text yet',
};

/** Shows the dictation that is going on, over the page. */
export const DictationBar = ({
  stage, startedAt, longest, problem, onDone, onRetry, onCancel,
}: DictationBarProps) => (
  <Flex
    className="dictation-bar"
    role="group"
    aria-label="Dictation"
    // Taking the press keeps focus, the caret and the keyboard in the editor.
    onMouseDown={(e: React.MouseEvent) => e.preventDefault()}
    position="fixed"
    left="50%"
    transform="translateX(-50%)"
    bottom="calc(var(--keyboard-inset) + max(var(--bottom-bar-height), var(--safe-area-inset-bottom)) + 0.75rem)"
    zIndex="docked"
    width="max-content"
    maxWidth="min(32rem, calc(100vw - 1rem))"
    alignItems="center"
    gap={3}
    paddingY={1}
    paddingLeft={3}
    paddingRight={1}
    borderRadius="md"
    bg="background.upper"
    color="foreground.primary"
    borderWidth="1px"
    borderStyle="solid"
    borderColor="separator.border"
    boxShadow="page"
    fontSize="sm"
    userSelect="none"
    animation="fade-in 150ms ease-out"
  >
    {stage === 'writing' || stage === 'asking'
      ? <Spinner size="sm" flexShrink={0} />
      : (
        <Box
          color={stage === 'listening' ? 'error' : 'foreground.secondary'}
          animation={stage === 'listening' ? 'pulse' : undefined}
          lineHeight="0"
          flexShrink={0}
        >
          <MicrophoneIcon boxSize={5} />
        </Box>
      )}
    <Box minWidth={0}>
      <Box role="status">
        <Text as="span" fontWeight="medium">{words[stage]}</Text>
        {stage === 'failed' && (
          <Text color="foreground.secondary">{problem} The recording is still here.</Text>
        )}
      </Box>
      {stage === 'listening' && startedAt && <Elapsed since={startedAt} longest={longest} />}
    </Box>
    <Flex gap={1} flexShrink={0} marginLeft="auto">
      <Button size="sm" variant="ghost" onClick={onCancel}>
        {stage === 'failed' ? 'Discard' : 'Cancel'}
      </Button>
      {stage === 'listening' && <Button size="sm" colorPalette="highlight" onClick={onDone}>Done</Button>}
      {stage === 'failed' && <Button size="sm" colorPalette="highlight" onClick={onRetry}>Try again</Button>}
    </Flex>
  </Flex>
);
