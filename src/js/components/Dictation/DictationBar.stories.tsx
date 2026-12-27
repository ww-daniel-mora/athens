import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { DictationBar, DictationBarProps } from './DictationBar';

const meta = preview.meta({ component: DictationBar });

const noop = () => { };

const bar = (props: Partial<DictationBarProps>) => (
  <DictationBar
    stage="listening"
    longest={300_000}
    onDone={noop}
    onRetry={noop}
    onCancel={noop}
    {...props}
  />
);

export const Asking = meta.story({ render: () => bar({ stage: 'asking' }) });

export const Listening = meta.story({ render: () => bar({ startedAt: Date.now() - 42_000 }) });

export const Writing = meta.story({ render: () => bar({ stage: 'writing' }) });

export const Failed = meta.story({
  render: () => bar({ stage: 'failed', problem: 'The speech service did not answer.' }),
});

export const FailedWithALongReason = meta.story({
  render: () => bar({
    stage: 'failed',
    problem: 'The speech service is busy with two other recordings. Wait a moment and then try again.',
  }),
});
