import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { expect, within } from 'storybook/test';
import { Box, Text } from '@chakra-ui/react';
import { ContextMenuProvider } from '../App/ContextMenuContext';
import { Taskbox } from '../Block/Taskbox';
import { Chip, ChipButton, ChipRow } from '../Chip/Chip';
import { BulletIcon } from '../Icons/Icons';
import { Row, RowButton, rowText } from './Row';

const middle = ({ top, height }: DOMRect) => top + height / 2;

const words = (element: Element) => {
  const range = document.createRange();
  range.selectNodeContents(element);
  return range.getClientRects()[0];
};

// Every story checks that the control is level with the first line of the text, and that
// the checkbox and the text of the first chip on each line start at one edge.
const meta = preview.meta({
  component: Row,
  // The menu of the checkbox.
  decorators: [Story => <ContextMenuProvider><Story /></ContextMenuProvider>],
  play: async ({ canvasElement }) => {
    const checkbox = canvasElement.querySelector('[data-task-status-indicator]');
    const control = checkbox ?? canvasElement.querySelector('svg');
    const line = middle(words(canvasElement.querySelector('p')!));
    if (control) await expect(Math.abs(middle(control.getBoundingClientRect()) - line)).toBeLessThan(1);

    const chips = within(canvasElement).getAllByText(/^(Task|To Do|Assignee|Due|Priority|Done)$/);
    const edge = chips[0].getBoundingClientRect().left;
    const firsts = chips.filter(chip => chip.getBoundingClientRect().left - edge < 5).map(chip => words(chip).left);
    if (checkbox) firsts.push(checkbox.getBoundingClientRect().left);
    await expect(Math.max(...firsts) - Math.min(...firsts)).toBeLessThan(1);
  },
});

const noop = () => { };
const long = 'Pack for the trip, and ask who has the tent, because the last time nobody did and we all slept in the car. ';

const checkbox = (status: string) =>
  <Taskbox status={status} options={['To Do', 'Doing', 'Done']} completeValue="Done" incompleteValue="To Do" onChange={noop} />;

const show = (width: string, lead: React.ReactNode, text: string) => (
  <Box width={width} p={4}>
    <Row lead={lead}><Text css={rowText}>{text}</Text></Row>
    <ChipRow>
      <Chip look="plain">Task</Chip>
      <Chip>To Do</Chip>
      <Chip look="empty">Assignee</Chip>
      <Chip look="empty">Due</Chip>
      <Chip look="empty">Priority</Chip>
      <ChipButton onClick={noop}>Done</ChipButton>
    </ChipRow>
  </Box>
);

export const Checkbox = meta.story({ render: () => show('30rem', checkbox('To Do'), 'Pack') });

export const Checked = meta.story({ render: () => show('30rem', checkbox('Done'), 'Pack') });

export const TextOfManyLines = meta.story({ render: () => show('18rem', checkbox('To Do'), long) });

// Every chip starts a line.
export const ChipsOfManyRows = meta.story({ render: () => show('7rem', checkbox('To Do'), 'Pack') });

export const Bullet = meta.story({ render: () => show('30rem', <RowButton aria-label="Bullet"><BulletIcon /></RowButton>, long) });

export const NoControl = meta.story({ render: () => show('30rem', null, 'Pack') });
