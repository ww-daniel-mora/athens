import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { Box } from '@chakra-ui/react';
import { expect, fn, userEvent } from 'storybook/test';
import { AnswerCard, AnswerCardProps } from './AnswerCard';

const meta = preview.meta({ component: AnswerCard });

const sources = [
  { uid: 'b1', text: 'The boiler was 240 euros, and the man took 60 for the work.', page: 'Boiler' },
  { uid: 'b2', text: 'Paid the last bill of the heating firm.', page: 'March 04, 2026' },
];

const card = (props: Partial<AnswerCardProps>) => (
  <Box width="43rem" maxWidth="100%" bg="background.upper">
    <AnswerCard
      model="Qwen3-4B"
      host="models.home"
      stage="answered"
      onAgain={fn()}
      onFurther={fn()}
      onStop={fn()}
      onOpen={fn()}
      {...props}
    />
  </Box>
);

export const Working = meta.story({ render: () => card({ stage: 'working' }) });

const onOpen = fn();

export const Answered = meta.story({
  render: () => card({ answer: 'The boiler cost 240 euros [1], and the work 60 euros [1]. It is paid [2].', sources, onOpen }),
  play: async ({ canvas }) => {
    onOpen.mockClear();
    await userEvent.click(canvas.getByRole('button', { name: /^Block 2:/ }));
    await expect(onOpen.mock.calls[0][0]).toBe('b2');
  },
});

export const AsHighAsBefore = meta.story({
  render: () => (
    <>
      {card({ stage: 'working' })}
      {card({ answer: `${'The boiler cost 240 euros, and the man came twice. '.repeat(12)}[1]`, sources })}
    </>
  ),
  play: async ({ canvas }) => {
    const [working, answered] = canvas.getAllByRole('group', { name: 'Answer' });
    await expect(answered.getBoundingClientRect().height).toBe(working.getBoundingClientRect().height);
  },
});

export const WithoutBlocks = meta.story({ render: () => card({ answer: 'The boiler cost 240 euros.' }) });

export const LookingFurther = meta.story({
  render: () => card({ answer: 'The boiler cost 240 euros [1].', sources: sources.slice(0, 1), further: 'working' }),
});

export const NoFullerAnswer = meta.story({
  render: () => card({ answer: 'The boiler cost 240 euros [1].', sources, further: 'failed', problem: 'The language model did not answer.' }),
});

export const NothingFits = meta.story({ render: () => card({ answer: null }) });

export const Failed = meta.story({ render: () => card({ stage: 'failed', problem: 'The language model did not answer.' }) });
