import * as React from 'react';
import { Box, ChakraProvider, Text } from '@chakra-ui/react';
import { theme } from '../../theme/theme';
import { Taskbox } from '../Block/Taskbox';
import { Chip, ChipButton, ChipRow } from '../Chip/Chip';
import { BulletIcon } from '../Icons/Icons';
import { Row, RowButton, rowText } from './Row';

const noop = () => { };
const long = 'Pack for the trip, and ask who has the tent, because the last time nobody did and we all slept in the car. ';

const checkbox = (status: string) =>
  <Taskbox status={status} options={['To Do', 'Doing', 'Done']} completeValue="Done" incompleteValue="To Do" onChange={noop} />;

const show = (width: string, lead: React.ReactNode, text: string) => (
  <ChakraProvider value={theme}>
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
  </ChakraProvider>
);

export const Checkbox = () => show('30rem', checkbox('To Do'), 'Pack');

export const Checked = () => show('30rem', checkbox('Done'), 'Pack');

export const TextOfManyLines = () => show('18rem', checkbox('To Do'), long);

export const ChipsOfManyRows = () => show('12rem', checkbox('To Do'), 'Pack');

export const Bullet = () => show('30rem', <RowButton aria-label="Bullet"><BulletIcon /></RowButton>, long);

export const NoControl = () => show('30rem', null, 'Pack');
