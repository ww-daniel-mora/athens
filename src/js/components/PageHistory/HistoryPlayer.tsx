import * as React from 'react';
import { Box, Button, Flex, IconButton, Text } from '@chakra-ui/react';
import { ChevronLeftIcon, ChevronRightIcon, PauseIcon, PlayIcon } from '@/Icons/Icons';

export interface HistoryPlayerProps {
  /** How many changes there are. */
  count: number;
  /** The change it is at; between two while one plays. */
  position: number;
  /** Who made the changes, from the first to the last: a colour for some in a row. */
  runs: { color: string; length: number }[];
  /** When the change was made. */
  when: string;
  /** Who made it. */
  who: string;
  isPlaying: boolean;
  speed: number;
  canRestore: boolean;
  onGoTo: (change: number) => void;
  onPlay: () => void;
  onPause: () => void;
  onFaster: () => void;
  onRestore: () => void;
  onDone: () => void;
}

// The middle of the thumb stays this far from both ends of the track.
const THUMB = '16px';

/** Moves through the history of a page, and plays it. */
export const HistoryPlayer = (props: HistoryPlayerProps) => {
  const { count, position, runs, when, who, isPlaying, speed, canRestore } = props;
  const change = Math.ceil(position);
  const playButton = React.useRef<HTMLButtonElement>(null);

  // What had focus is gone: the menu of the page that this covers.
  React.useEffect(() => playButton.current?.focus({ preventScroll: true }), []);

  return (
    <Box
      as="section"
      className="history-player"
      aria-label="Page history"
      onKeyDown={(e: React.KeyboardEvent) => {
        if (e.key === 'Escape') {
          e.stopPropagation();
          props.onDone();
        }
      }}
      position="sticky"
      bottom={0}
      zIndex={4}
      alignSelf="center"
      width="100%"
      maxWidth="54rem"
      marginTop="auto"
      paddingX={4}
      paddingTop={2}
      paddingBottom={3}
      bg="background.upper"
      border="1px solid"
      borderBottom="0"
      borderColor="separator.divider"
      borderTopRadius="lg"
      boxShadow="page"
    >
      <Box position="relative" height="var(--touch-target)">
        <input
          type="range"
          aria-label="Change"
          aria-valuetext={`${when}, ${who}`}
          min={0}
          max={count}
          // Whole changes, for a finger and for the arrow keys. Playing goes between them.
          step={isPlaying ? 'any' : 1}
          value={position}
          onChange={e => props.onGoTo(Math.round(Number(e.target.value)))}
          style={{ width: '100%', height: '100%', margin: 0, accentColor: 'var(--chakra-colors-link)', cursor: 'pointer' }}
        />
        <Flex
          aria-hidden
          position="absolute"
          left={`calc(${THUMB} / 2)`}
          right={`calc(${THUMB} / 2)`}
          bottom="4px"
          height="4px"
          pointerEvents="none"
        >
          {runs.map(({ color, length }, i) => (
            <Box key={i} flex={`${length} 1 0`} minWidth={0} borderRightWidth="1px" borderColor="background.upper" borderRadius="1px" bg={color} />
          ))}
        </Flex>
      </Box>
      <Flex wrap="wrap" align="center" gap={2} css={{ '& button': { minWidth: 'var(--touch-target)', minHeight: 'var(--touch-target)' } }}>
        <IconButton aria-label="Previous change" variant="ghost" disabled={change <= 0} onClick={() => props.onGoTo(change - 1)}>
          <ChevronLeftIcon />
        </IconButton>
        <IconButton ref={playButton} aria-label={isPlaying ? 'Pause' : 'Play'} bg="link" color="background.upper" _hover={{ bg: 'link', opacity: 0.9 }} onClick={isPlaying ? props.onPause : props.onPlay}>
          {isPlaying ? <PauseIcon /> : <PlayIcon />}
        </IconButton>
        <IconButton aria-label="Next change" variant="ghost" disabled={change >= count} onClick={() => props.onGoTo(Math.floor(position) + 1)}>
          <ChevronRightIcon />
        </IconButton>
        <Button variant="ghost" aria-label={`Speed ${speed}×`} onClick={props.onFaster}>{speed}×</Button>
        <Box className="history-when" flex="1 1 11rem" order={{ base: 1, md: 0 }} fontSize="sm">
          <Text>{when}</Text>
          <Text color="foreground.secondary">{who}</Text>
        </Box>
        <Button order={{ base: 1, md: 0 }} disabled={!canRestore} onClick={props.onRestore}>Restore</Button>
        <Button variant="ghost" marginLeft={{ base: 'auto', md: 0 }} onClick={props.onDone}>Done</Button>
      </Flex>
    </Box>
  );
};
