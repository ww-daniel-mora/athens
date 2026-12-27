import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { Box } from '@chakra-ui/react';
import { HistoryLine, HistoryLines } from './HistoryLine';
import { HistoryPlayer, HistoryPlayerProps } from './HistoryPlayer';

const meta = preview.meta({ component: HistoryPlayer });

const noop = () => { };
const ann = '#b3421e';
const ben = '#0b7a75';

const player = (props: Partial<HistoryPlayerProps>) => (
  <HistoryPlayer
    count={8}
    position={8}
    runs={[ann, ben, ben, ann, ann, ben, ann, ben].map(color => ({ color, length: 1 }))}
    when="December 26, 2026 3:58pm"
    who="Ben"
    isPlaying={false}
    speed={1}
    canRestore={false}
    onGoTo={noop}
    onPlay={noop}
    onPause={noop}
    onFaster={noop}
    onRestore={noop}
    onDone={noop}
    {...props}
  />
);

const page = (children: React.ReactNode, props: Partial<HistoryPlayerProps>) => (
  <Box display="flex" flexDirection="column" minHeight="24rem">
    <HistoryLines>{children}</HistoryLines>
    {player(props)}
  </Box>
);

export const LastChange = meta.story({ render: () => page(
  <HistoryLine uid="a" depth={0}>Budget: 14,000, including appliances</HistoryLine>, {}) });

export const Playing = meta.story({ render: () => page(
  <>
    <HistoryLine uid="a" depth={0}>Timeline</HistoryLine>
    <HistoryLine uid="b" depth={1} label="Owner">Ann</HistoryLine>
    <HistoryLine uid="c" depth={1} cursor={{ text: 'Empty the cup', caret: 13, name: 'Ben', color: ben }} />
  </>,
  { position: 5.4, isPlaying: true, speed: 2, canRestore: true }) });

export const ManyChangesAndLongNames = meta.story({ render: () => page(
  <HistoryLine uid="a" depth={3} cursor={{ text: 'A long line of text that goes on until it wraps around at the end of a small screen', caret: 9, name: 'Maximiliane von Hohenstein', color: ann }} />,
  { count: 900, position: 450, who: 'Maximiliane von Hohenstein', canRestore: true, runs: [{ color: ann, length: 300 }, { color: ben, length: 100 }, { color: ann, length: 500 }] }) });
