import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { expect } from 'storybook/test';
import { DictationBar, DictationBarProps } from './DictationBar';

const meta = preview.meta({ component: DictationBar });

const noop = () => { };
const speech = () => 0.05 + 0.1 * Math.random();
const silence = () => 0;

const bar = (props: Partial<DictationBarProps>) => (
  <DictationBar
    stage="listening"
    place="After “Ask Ann about”"
    longest={300_000}
    loudness={speech}
    onDone={noop}
    onRetry={noop}
    onCancel={noop}
    {...props}
  />
);

export const Asking = meta.story({ render: () => bar({ stage: 'asking' }) });

export const AskingForLong = meta.story({
  render: () => bar({ stage: 'asking' }),
  play: async ({ canvas }) => {
    await canvas.findByText('Waiting for the microphone', {}, { timeout: 3000 });
  },
});

const since = (milliseconds: number) => Date.now() - milliseconds;

export const Listening = meta.story({ render: () => bar({ startedAt: since(42_000) }) });

export const WithALongPlace = meta.story({
  render: () => bar({ startedAt: since(7_000), place: 'New block in Everything about the garden behind the old house' }),
});

export const NoSoundYet = meta.story({
  render: () => bar({ startedAt: since(4_000), loudness: silence }),
  play: async ({ canvas }) => {
    await expect(canvas.getByRole('status')).toHaveTextContent('No sound yet');
  },
});

export const LoudnessNotKnown = meta.story({
  render: () => bar({ startedAt: since(4_000), loudness: () => null }),
  play: async ({ canvas }) => {
    await canvas.findByText('Listening');
  },
});

export const AlmostFull = meta.story({
  render: () => bar({ startedAt: since(280_000) }),
  play: async ({ canvas }) => {
    await canvas.findByText('20 s left');
  },
});

export const Writing = meta.story({ render: () => bar({ stage: 'writing' }) });

export const WritingForLong = meta.story({
  render: () => bar({ stage: 'writing' }),
  play: async ({ canvas }) => {
    await canvas.findByText('The first one can take half a minute.', {}, { timeout: 6000 });
  },
});

export const Failed = meta.story({
  render: () => bar({ stage: 'failed', problem: 'The speech service did not answer.' }),
});

export const FailedWithALongReason = meta.story({
  render: () => bar({
    stage: 'failed',
    problem: 'The speech service is busy with two other recordings. Wait a moment and then try again.',
  }),
});
