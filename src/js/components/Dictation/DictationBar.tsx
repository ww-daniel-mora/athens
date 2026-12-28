import * as React from 'react';
import { Box, Button, Flex, IconButton, Spinner, Text } from '@chakra-ui/react';
import { XmarkIcon } from '@/Icons/Icons';

export interface DictationBarProps {
  stage: 'asking' | 'listening' | 'writing' | 'failed';
  /** Words for where the text goes. */
  place: string;
  /** When it began to listen, in milliseconds since 1970. */
  startedAt?: number | null;
  /** The milliseconds after which it stops listening. */
  longest: number;
  /** How loud it is at the microphone now, from 0 to 1; null when not known. */
  loudness: () => number | null;
  /** What went wrong, when it failed. */
  problem?: string | null;
  onDone: () => void;
  onRetry: () => void;
  onCancel: () => void;
}

const SOUND = 0.01;
const SILENT_FOR = 3000;
const LAST = 30_000;
const BARS = 5;

const clock = (milliseconds: number) => {
  const seconds = Math.max(0, Math.floor(milliseconds / 1000));
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
};

/** Whether `milliseconds` have passed since this was shown. */
const useAfter = (milliseconds: number) => {
  const [passed, setPassed] = React.useState(false);
  React.useEffect(() => {
    const timer = setTimeout(() => setPassed(true), milliseconds);
    return () => clearTimeout(timer);
  }, [milliseconds]);
  return passed;
};

/** How loud it was just now, the newest last, and whether there was any sound yet. */
const useSound = (loudness: () => number | null) => {
  const [levels, setLevels] = React.useState<number[]>(() => Array(BARS).fill(0));
  const [heard, setHeard] = React.useState(false);
  React.useEffect(() => {
    const still = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    const timer = setInterval(() => {
      const level = loudness();
      // Where it is not known there is nothing to warn about.
      if (level === null || level > SOUND) setHeard(true);
      setLevels(before => [...before.slice(1), level ?? 0]);
    }, still ? 250 : 100);
    return () => clearInterval(timer);
  }, [loudness]);
  return { levels, heard };
};

const SoundBars = ({ levels }: { levels: number[] }) => (
  <Flex aria-hidden className="dictation-sound" gap="2px" alignItems="center" height="22px" flexShrink={0}>
    {levels.map((level, i) => (
      <Box
        key={i}
        width="3px"
        borderRadius="full"
        bg="error"
        transition="height 100ms linear"
        _motionReduce={{ transition: 'none' }}
        // Speech is around 0.1 here.
        style={{ height: `${3 + 19 * Math.min(1, Math.sqrt(level * 4))}px` }}
      />
    ))}
  </Flex>
);

interface LinesProps {
  title: string;
  /** Next to the title, and not read out. */
  time?: string;
  detail?: string | null;
}

const Lines = ({ title, time, detail }: LinesProps) => (
  <Box minWidth={0} flex="1">
    <Flex gap={2} fontSize="sm" lineHeight="1.25rem">
      <Text as="span" fontWeight="medium" truncate>{title}</Text>
      {time && (
        <Text as="span" aria-hidden color="foreground.secondary" fontVariantNumeric="tabular-nums" whiteSpace="nowrap">
          {time}
        </Text>
      )}
    </Flex>
    <Text fontSize="xs" lineHeight="1rem" color="foreground.secondary" truncate>{detail}</Text>
  </Box>
);

const Asking = ({ place }: { place: string }) => {
  const long = useAfter(1000);
  return (
    <>
      <Spinner size="sm" flexShrink={0} />
      {long
        ? <Lines title="Waiting for the microphone" detail="Allow it if the browser asks." />
        : <Lines title="Starting" detail={place} />}
    </>
  );
};

const Listening = ({ place, startedAt, longest, loudness }: Pick<DictationBarProps, 'place' | 'startedAt' | 'longest' | 'loudness'>) => {
  // It draws again with each sound level, which keeps the time right too.
  const { levels, heard } = useSound(loudness);
  const listenedFor = Math.min(Date.now() - (startedAt ?? Date.now()), longest);
  const left = longest - listenedFor;
  const silent = !heard && listenedFor >= SILENT_FOR;
  return (
    <>
      <SoundBars levels={levels} />
      <Lines
        title={silent ? 'No sound yet' : 'Listening'}
        time={left <= LAST ? `${Math.ceil(left / 1000)} s left` : clock(listenedFor)}
        detail={silent ? 'Is the right microphone on?' : place}
      />
    </>
  );
};

const Writing = ({ place }: { place: string }) => {
  const long = useAfter(4000);
  return (
    <>
      <Spinner size="sm" flexShrink={0} />
      <Lines title="Writing it down" detail={long ? 'The first one can take half a minute.' : place} />
    </>
  );
};

const MainButton = ({ onClick, children }: { onClick: () => void; children: React.ReactNode }) => (
  <Button
    size="sm"
    flexShrink={0}
    bg="highlight"
    color="highlightContrast"
    fontWeight="semibold"
    onClick={onClick}
  >
    {children}
  </Button>
);

const Failed = ({ problem, onRetry, onCancel }: Pick<DictationBarProps, 'problem' | 'onRetry' | 'onCancel'>) => (
  <Box flex="1" minWidth={0} padding={2}>
    <Box role="status" fontSize="sm">
      <Text fontWeight="medium">No text yet</Text>
      <Text color="foreground.secondary">{problem} The recording is still here.</Text>
    </Box>
    <Flex gap={2} marginTop={2} justifyContent="flex-end">
      <Button size="sm" variant="ghost" onClick={onCancel}>Discard</Button>
      <MainButton onClick={onRetry}>Try again</MainButton>
    </Flex>
  </Box>
);

/** Shows the dictation that is going on, over the page. */
export const DictationBar = (props: DictationBarProps) => {
  const { stage, onDone, onCancel } = props;
  return (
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
      width="min(352px, calc(100vw - 1rem))"
      minHeight="52px"
      alignItems="center"
      gap={3}
      padding={1}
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
      {stage === 'failed' ? <Failed {...props} /> : (
        <>
          {/* Away from Done, so that a thumb does not mix them up. */}
          <IconButton size="sm" variant="ghost" aria-label="Cancel" flexShrink={0} color="foreground.secondary" onClick={onCancel}>
            <XmarkIcon />
          </IconButton>
          <Flex role="status" flex="1" minWidth={0} alignItems="center" gap={3}>
            {stage === 'asking' && <Asking place={props.place} />}
            {stage === 'listening' && <Listening {...props} />}
            {stage === 'writing' && <Writing place={props.place} />}
          </Flex>
          {stage === 'listening' && <MainButton onClick={onDone}>Done</MainButton>}
        </>
      )}
    </Flex>
  );
};
