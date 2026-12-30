import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { Flex } from '@chakra-ui/react';
import { expect, fn, userEvent } from 'storybook/test';
import { AskIcon } from '@/Icons/Icons';
import { AskView, AskViewProps } from './AskView';
import { BoxLine } from './BoxLine';

const meta = preview.meta({ component: AskView });

const question = 'What did the new boiler cost?';
const sources = [
  { uid: 'b1', text: 'The boiler was 240 euros, and the man took 60 for the work.', page: 'Boiler' },
  { uid: 'b2', text: 'Paid the last bill of the heating firm.', page: 'March 04, 2026' },
];

const box = (props: Partial<AskViewProps>) => (
  <Flex direction="column" width="45rem" maxWidth="100%" height="32rem" bg="background.upper">
    <AskView
      graphName="Home"
      model="Qwen3-4B"
      host="models.home"
      words={props.question ?? ''}
      searchKeys="Ctrl+K"
      onType={fn()}
      onAsk={fn()}
      onFurther={fn()}
      onStop={fn()}
      onOpen={fn()}
      onSearch={fn()}
      onClose={fn()}
      {...props}
    />
  </Flex>
);

const onAsk = fn();
const onType = fn();

export const Empty = meta.story({
  render: () => box({ onAsk, onType }),
  play: async ({ canvas }) => {
    onAsk.mockClear();
    const field = canvas.getByRole('textbox', { name: 'Your question' });
    await expect(canvas.getByRole('button', { name: 'Ask' })).toBeDisabled();
    await userEvent.type(field, `${question}{Enter}`);
    await expect(onAsk).toHaveBeenCalledExactlyOnceWith(question);
    await expect(field).toHaveValue(question);
    await expect(onType).toHaveBeenLastCalledWith(question);
    await expect(canvas.getByRole('button', { name: /Search for/ })).toHaveTextContent(question);
  },
});

export const Working = meta.story({ render: () => box({ stage: 'working', question, found: sources }) });

const onOpen = fn();

export const Answered = meta.story({
  render: () => box({ stage: 'answered', question, answer: 'The boiler cost 240 euros [1], and the work 60 euros [1]. It is paid [2].', sources, onOpen }),
  play: async ({ canvas }) => {
    onOpen.mockClear();
    await userEvent.click(canvas.getByRole('button', { name: /^Block 2:/ }));
    await expect(onOpen.mock.calls[0][0]).toBe('b2');
  },
});

export const AnsweredWithoutBlocks = meta.story({
  render: () => box({ stage: 'answered', question, answer: 'The boiler cost 240 euros.', found: sources }),
});

export const LookingFurther = meta.story({
  render: () => box({ stage: 'answered', question, answer: 'The boiler cost 240 euros [1].', sources: sources.slice(0, 1), further: 'working' }),
});

export const LookedFurther = meta.story({
  render: () => box({ stage: 'answered', question, answer: 'With the work it was 300 euros [1].', sources, further: 'done' }),
});

export const NoFullerAnswer = meta.story({
  render: () => box({ stage: 'answered', question, answer: 'The boiler cost 240 euros [1].', sources, further: 'failed', problem: 'The language model did not answer.' }),
});

export const NothingFits = meta.story({ render: () => box({ stage: 'answered', question: 'Who is the king?', answer: null }) });

export const Failed = meta.story({
  render: () => box({ stage: 'failed', question, found: sources, problem: 'The language model did not answer.' }),
});

export const LineInSearch = meta.story({
  render: () => <BoxLine icon={AskIcon} does="Ask" words={question} keys="Ctrl+Shift+K" isTinted onClick={fn()} />,
});
